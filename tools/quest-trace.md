# Quest event tracing

The existing coverage totals answer whether an action or condition type has a registered handler.
Trace mode connects the quest row to the groups, listeners and literal progress writes that can
supply its events. It is an offline review aid. It never loads player data or executes Lua.

Use Python 3.10 or newer from the repository root. No additional dependencies are required.
Use the quest table and scripts from the same resource release. A ZIP should have one
`ExcelBinOutput/QuestExcelConfigData.json` entry, optionally below a shared prefix.
Use an extracted root containing `Scripts/Scene` and optionally `BinOutput/Quest` instead
of the ZIP if preferred. Run only on trusted local resources.

```sh
python tools/quest-coverage.py resources/ExcelBinOutput/QuestExcelConfigData.json --trace-resources resources --step 7902713 > trace.json
python tools/quest-coverage.py resources/ExcelBinOutput/QuestExcelConfigData.json --trace-resources resources --compare trace.json --fail-on-loss > next.json
python -m unittest discover -s tools -p test_quest_trace.py
```

Omit the new options to keep the original report. Repeat `--step` for specific IDs or use
`--all-steps` to include the whole graph. The scan always includes the full table. IDs appear
as string keys in JSON. Avoid committing locally generated reports or resources.

## Reading a trace

1. Open `trace.steps[step]`. Follow `requires` and `required_by` to see mandatory finished-state
   dependencies. Multiple prerequisites require explicit AND. OR, mixed operators and state zero
   are not interpreted as mandatory prerequisites. Check `table_state_zero` against chapter data.
2. For a scene notification, check `notifications` for the intended phase, file and source.
   The reverse check starts from each numeric Lua quest listener and looks for the matching
   scene, group and phase in quest actions. A missing action can be as useful as a missing listener.
3. For a Lua objective, inspect `progress`. A literal producer includes a file coordinate and line.
   For example, a listener filtering on a cutscene ID still needs a matching source and the correct
   completion arguments from the server. A trigger in a non-initial suite merits an activation check.
4. Group repeated findings by code. `first_by_order` selects one early review candidate per parent,
   not a guaranteed entry point. Verify the actual route, payload, reward and reconnect behavior.

For hidden mandatory steps, the empty-gate check uses the flattened finish conditions.
The runtime being audited does not import chapter objectives. The diagnostic field
`chapter_finish_rows` shows possible recovery data separately. Forks that import them
should verify the effective conditions before treating this signal as a regression.

The scanner follows the table-first action fallback per phase. It considers named rows in
`BinOutput/Quest/<mainId>.json` where the table contains no typed actions. It indexes registered
Java annotations rather than running the server registry. It recognizes exported flat Lua
trigger tables, literal `ScriptLib.AddQuestProgress` calls, and sequential fixed suites.
Function association is approximate. Shared scripts, computed keys, runtime group changes,
custom recovery code and client events may supply a link the scan cannot see.
A listed emitter may never run. An empty gate can be intentional.

The selected source tree controls notification parsing. Trace mode defaults to the original
single-group integer parser. It accepts trimmed lists when ExecNotifyGroupLua delegates to
ExecRegisterDynamicGroupOnly.parseGroupIds. Check `group_list_support` when comparing forks
with custom parsers. A source expression such as `"1" .. suffix` is not indexed as a literal.

## Regression checks

Each evidence key is `[subId, check, subject]`. `findings` contains review candidates and
`observed` contains the checked keys without a finding. Compare reports from the same schema.
Only a previously observed key now flagged counts as `lost`. The reverse is `restored`.
A missing key with no earlier observation is `new_unverified`. A finding no longer checked
is not credited as a repair. Changing a key or removing a whole row can remove a check.
This is not a structural diff of all quest data. The comparison does not prove a runtime regression.

Exit status is 1 only for losses with `--fail-on-loss`, 2 for argument or input errors,
and 0 for a normal scan. Keep the old baseline until a reviewer accepts the differences.
