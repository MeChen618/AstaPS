"""Run with python -m unittest discover -s tools -p test_quest_trace.py."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from zipfile import ZipFile

from quest_trace import NOTIFY, STATE, LUA, compare, cycles, dependencies, targets, trace


def row(step, **fields):
    return dict(mainId=42, subId=step, **fields)


def requires(step):
    return {"type": STATE, "param": [step, 3]}


def notify(groups):
    return {"type": NOTIFY, "param": ["3", groups]}


class TraceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.file = self.root / "Scripts/Scene/3/scene3_group41.lua"
        self.file.parent.mkdir(parents=True)
        self.file.write_text('t = { event = EventType.EVENT_QUEST_START, source = "1" }')

    def scan(self, *rows):
        return trace(rows, self.root, {NOTIFY, LUA}, None)

    def test_scalar_executor_loses_a_single_target_replaced_with_a_list(self):
        before = self.scan(row(1, beginExec=[notify("41")]))
        for value in ("41,42", " 41"):
            after = self.scan(row(1, beginExec=[notify(value)]))
            self.assertFalse(after["steps"][1]["notifications"])
            self.assertIn((1, "invalid_notification", "beginExec"), compare(before, after)["lost"])

    def test_expression_is_not_a_literal_source_or_a_wildcard(self):
        step = row(1, beginExec=[notify("41")])
        before = self.scan(step)
        for value in ('"1" .. "2"', '"" .. other', '"1" .. suffix'):
            self.file.write_text('t = {event=EventType.EVENT_QUEST_START,source=' + value + '}')
            self.assertEqual(compare(before, self.scan(step))["lost"],
                             [(1, "listener_not_seen", "beginExec/3/41")])

    def test_scalar_scene_and_list_of_groups(self):
        self.assertEqual(targets(["3", "41, 42,41"], group_lists=True), (3, [41, 42]))
        for params in ([], ["3"], ["3", "1,"], ["3", "1,0"], ["3", "2147483648"]):
            self.assertIsNone(targets(params, group_lists=True))

    def test_reverse_link_survives_removal_of_an_action(self):
        good = self.scan(row(1, beginExec=[notify("41")]))
        bad = self.scan(row(1))
        lost = [(1, "notification_not_seen", "START/3/41")]
        self.assertEqual(compare(good, bad)["lost"], lost)
        self.assertEqual(compare(bad, good)["restored"], lost)

    def test_wrong_phase_and_missing_file_have_distinct_causes(self):
        result = self.scan(row(1, finishExec=[notify("41"), notify("42")]))
        self.assertEqual(result["counts"], {
            "group_file_not_seen": 1, "listener_not_seen": 1, "notification_not_seen": 1})
        self.assertEqual(result["stats"]["notification_targets"], 2)

    def test_missing_source_is_not_an_explicit_quest_wildcard(self):
        self.file.write_text('t = {event=EventType.EVENT_QUEST_START,action="run"}')
        self.assertEqual(self.scan(row(1, beginExec=[notify("41")]))["counts"],
                         {"listener_not_seen": 1})

    def test_wildcards_and_dynamic_source(self):
        self.file.write_text('t = {event=EventType.EVENT_QUEST_START,source=""}')
        self.assertFalse(self.scan(row(1, beginExec=[notify("41")]))["findings"])
        self.file.write_text('t = {event=EventType.EVENT_QUEST_START,source=dynamic}')
        self.assertEqual(self.scan(row(1, beginExec=[notify("41")]))["counts"],
                         {"listener_not_seen": 1})

    def test_native_fallback_does_not_merge_with_valid_table_actions(self):
        native = self.root / "BinOutput/Quest/42.json"
        native.parent.mkdir(parents=True)
        native.write_text(json.dumps({"subQuests": [row(1, beginExec=[notify("41")])]}))
        result = self.scan(row(1, beginExec=[{}]))
        self.assertEqual(result["steps"][1]["notifications"][0]["origin"], "bin")
        result = self.scan(row(1, beginExec=[notify("42")]))
        self.assertEqual(result["stats"]["notification_targets"], 1)
        self.assertEqual(result["counts"]["notification_not_seen"], 1)

    def test_literal_progress_has_function_source_and_line(self):
        self.file.write_text("""
        t = {event=EventType.EVENT_CUTSCENE_END,source="123",action="resume"}
        function resume(context, evt)
            ScriptLib.AddQuestProgress(context, "key--1")
        end
        """)
        step = row(1, finishCond=[{"_type": LUA, "_param_str": "key--1"}])
        data = self.scan(step)["steps"][1]["progress"][0]["emitters"]
        self.assertEqual(data, [dict(scene=3, group=41, line=4, function="resume",
                                     listeners=[("CUTSCENE_END", "123")])])

    def test_inactive_suite_is_a_hint_not_a_missing_emitter(self):
        source = """
init_config = { suite = 1, rand_suite = false }
triggers = {{name="SELECT_OPTION_5",event=EventType.EVENT_SELECT_OPTION,action="run"}}
suites = { {triggers={}}, {triggers={"SELECT_OPTION_5"}} }
function run(context,evt)
    ScriptLib.AddQuestProgress(context, "key")
end
"""
        self.file.write_text(source)
        step = row(1, finishCond=[dict(type=LUA, param_str="key")])
        result = self.scan(step)
        self.assertEqual(result["counts"], {"check_suite_activation": 1})
        event = result["steps"][1]["progress"][0]["emitters"][0]
        self.assertEqual(event["trigger_suites"], [2])
        self.assertEqual(event["initial_suite"], 1)
        for change in ("suite = 2", "suite = 0", "suite = 1, rand_suite = true"):
            self.file.write_text(source.replace("suite = 1", change))
            self.assertFalse(self.scan(step)["findings"])

    def test_comments_strings_and_computed_keys_do_not_count(self):
        self.file.write_text("""
        -- ScriptLib.AddQuestProgress(context, 'a')
        --[=[ ScriptLib.AddQuestProgress(context, "a") ]=]
        local fake = "ScriptLib.AddQuestProgress(context, 'a')"
        local doc = [[ ScriptLib.AddQuestProgress(context, "a") ]]
        ScriptLib.AddQuestProgress(context, "a" .. suffix)
        """)
        self.assertEqual(self.scan(row(1, finishCond=[dict(type=LUA, param_str="a")]))["counts"],
                         {"literal_emitter_not_seen": 1})

    def test_alternatives_and_placeholders_are_not_mandatory(self):
        cases = [requires(1), requires(2)]
        for op in (None, "LOGIC_OR", "LOGIC_NOT", "LOGIC_A_OR_ETCAND"):
            self.assertEqual(dependencies(row(3, acceptCond=cases, acceptCondComb=op), {}), [])
        self.assertEqual(dependencies(row(3, acceptCond=cases, acceptCondComb="LOGIC_AND"), {}), [1, 2])
        result = self.scan(row(2, acceptCond=[requires(0)]))
        self.assertTrue(result["steps"][2]["table_state_zero"])
        self.assertFalse(result["findings"])

    def test_native_objective_alone_does_not_close_a_hidden_gate(self):
        file = self.root / "BinOutput/Quest/42.json"
        file.parent.mkdir(parents=True)
        goal = dict(type=LUA, param_str="arrived")
        file.write_text(json.dumps({"subQuests": [row(1, finishCond=[goal])]}))
        gate = row(1, showType="QUEST_HIDDEN", finishCond=[goal])
        child = row(2, acceptCond=[requires(1)])
        before = self.scan(gate, child)
        gate["finishCond"] = []
        after = self.scan(gate, child)
        self.assertEqual(compare(before, after)["lost"], [(1, "hidden_empty_gate", "finishCond")])
        self.assertEqual(after["steps"][1]["chapter_finish_rows"], 1)

    def test_hidden_gate_and_downstream_trace(self):
        result = self.scan(row(1, showType="QUEST_HIDDEN", order=3),
                           row(2, acceptCond=[requires(1)], order=1),
                           row(3, acceptCond=[requires(2)]))
        self.assertEqual(result["steps"][3]["flagged_predecessors"], [1])
        self.assertEqual(result["steps"][1]["required_by"], [2])

    def test_missing_prerequisite_and_cycle_do_not_recurse(self):
        result = self.scan(row(1, acceptCond=[requires(2)]), row(2, acceptCond=[requires(1)]),
                           row(3, acceptCond=[requires(3)]), row(4, acceptCond=[requires(99)]))
        self.assertEqual(result["cycles"], [[1, 2], [3]])
        self.assertEqual(result["counts"]["missing_predecessor"], 1)
        self.assertEqual(list(cycles({i: [i + 1] for i in range(3000)})), [])

    def test_new_unknown_does_not_become_a_regression_or_a_fix(self):
        old, new = self.scan(row(2)), self.scan(row(2, acceptCond=[requires(80)]))
        self.assertFalse(compare(old, new)["lost"])
        self.assertTrue(compare(old, new)["new_unverified"])
        self.assertFalse(compare(new, old)["restored"])
        self.assertTrue(compare(new, old)["no_longer_checked"])

    def test_ambiguous_or_empty_input_is_rejected(self):
        with self.assertRaises(ValueError):
            self.scan(row(1), row(1))
        with self.assertRaises(ValueError):
            trace([row(1)], self.root, set(), [99])
        with self.assertRaises(ValueError):
            trace([row(1)], self.root / "Scripts", set())

    def test_archive_matches_tree_without_extraction(self):
        archive = self.root / "pack.zip"
        with ZipFile(archive, "w") as z:
            z.writestr("pack/ExcelBinOutput/QuestExcelConfigData.json", "[]")
            z.write(self.file, "pack/" + self.file.relative_to(self.root).as_posix())
        self.assertEqual(self.scan(row(1)), trace([row(1)], archive, {NOTIFY, LUA}, None))

    def test_cli_checks_the_selected_source_tree(self):
        table = self.root / "rows.json"
        table.write_text(json.dumps([row(1, beginExec=[notify("41,42")])]))
        path = self.root / "src/main/java/emu/grasscutter/game/quest/exec/ExecNotifyGroupLua.java"
        path.parent.mkdir(parents=True)
        cli = [sys.executable, str(Path(__file__).with_name("quest-coverage.py")), str(table),
               "--source-root", str(self.root), "--trace-resources", str(self.root)]
        call = "ExecRegisterDynamicGroupOnly.parseGroupIds(params[1]);"
        path.write_text("// " + call + "\\nInteger.parseInt(params[1]);")
        scalar = json.loads(subprocess.check_output(cli))["trace"]
        self.assertFalse(scalar["group_list_support"])
        self.assertEqual(scalar["counts"]["invalid_notification"], 1)
        path.write_text("int[] groupIds = " + call)
        batch = json.loads(subprocess.check_output(cli))["trace"]
        self.assertTrue(batch["group_list_support"])
        self.assertEqual(batch["stats"]["notification_targets"], 2)

    def test_cli_default_and_explicit_loss_gate(self):
        table = self.root / "rows.json"
        table.write_text(json.dumps([row(1, beginExec=[notify("41")])]))
        cli = [sys.executable, str(Path(__file__).with_name("quest-coverage.py")), str(table)]
        basic = json.loads(subprocess.check_output(cli))
        self.assertNotIn("trace", basic)
        cli.extend(["--trace-resources", str(self.root), "--step", "1"])
        baseline = self.root / "old.json"
        baseline.write_bytes(subprocess.check_output(cli))
        cli.extend(["--compare", str(baseline), "--fail-on-loss"])
        self.assertFalse(json.loads(subprocess.check_output(cli))["comparison"]["lost"])
        self.file.write_text("-- no listener")
        result = subprocess.run(cli, stdout=subprocess.PIPE)
        self.assertEqual(result.returncode, 1)
        self.assertEqual(json.loads(result.stdout)["comparison"]["lost"],
                         [[1, "listener_not_seen", "beginExec/3/41"]])
