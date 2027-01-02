package emu.grasscutter.scripts;

import static emu.grasscutter.config.Configuration.SERVER;
import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.SceneGroupInstance;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.scripts.data.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

@ExtendWith(ServerResourceFixture.class)
final class BanRefreshSuiteTest {
    private static final int GROUP = 78;
    private static final String SCRIPT =
            """
            init_config = { suite = 1 }
            monsters = {}
            gadgets = {}
            npcs = {}
            regions = {}
            triggers = {}
            variables = {}
            suites = {
                {monsters={},gadgets={},regions={},triggers={},ban_refresh=true},
                {monsters={},gadgets={},regions={},triggers={},ban_refresh=true},
                {monsters={},gadgets={},regions={},triggers={}},
                {monsters={},gadgets={},regions={},triggers={},ban_refresh=true},
                {monsters={},gadgets={},regions={},triggers={}}
            }
            """;

    @TempDir Path directory;
    private final TestWorld.TestPlayer player = new TestWorld.TestPlayer();
    private SceneGroupInstance instance;
    private SceneScriptManager scripts;
    private boolean enabled;

    @BeforeEach
    void setup() throws Exception {
        enabled = SERVER.game.enableScriptInBigWorld;
        SERVER.game.enableScriptInBigWorld = false;
        ScriptLoader.init();
        var path = Files.createTempFile(directory, "ban", ".lua");
        Files.writeString(path, SCRIPT);
        var group = SceneGroup.of(GROUP);
        group.overrideScriptPath = path.toAbsolutePath().toString();
        var loaded = group.load(3);
        instance = new SceneGroupInstance(loaded, player);
        var scene =
                new TestWorld.TestScene(TestWorld.create(player), 3, SceneType.SCENE_WORLD) {
                    @Override
                    public SceneScriptManager getScriptManager() {
                        return scripts == null ? super.getScriptManager() : scripts;
                    }
                };
        scripts =
                new SceneScriptManager(scene) {
                    @Override
                    public SceneGroupInstance getGroupInstanceById(int id) {
                        return id == GROUP ? instance : null;
                    }

                    @Override
                    public SceneGroupInstance getCachedGroupInstanceById(int id) {
                        return getGroupInstanceById(id);
                    }

                    @Override
                    public void addEntities(List<? extends GameEntity> entities) {}

                    @Override
                    public Future<?> callEvent(ScriptArgs args) {
                        return CompletableFuture.completedFuture(null);
                    }
                };
        player.setScene(scene);
    }

    @AfterEach
    void restore() {
        SERVER.game.enableScriptInBigWorld = enabled;
    }

    @Test
    void explicitRefreshCompletesTheDeferredBanRefreshSwitch() {
        assertEquals(1, scripts.restoreGroup(instance, 0));
        assertEquals(1, instance.getActiveSuiteId());
        assertTrue(scripts.refreshGroupSuite(GROUP, 3));
        assertEquals(3, instance.getActiveSuiteId());
    }

    @Test
    void restoreWithAnExplicitSuiteAlsoCompletesTheDeferredSwitch() {
        instance.setActiveSuiteId(2);
        assertEquals(3, scripts.restoreGroup(instance, 3));
        assertEquals(3, instance.getActiveSuiteId());
    }

    @Test
    void directRefreshStillWaitsForASecondRequestToTheSameSuite() {
        assertEquals(1, scripts.restoreGroup(instance, 0));
        assertEquals(0, scripts.refreshGroup(instance, 3, false));
        assertEquals(1, instance.getActiveSuiteId());
        assertEquals(3, instance.getTargetSuiteId());
        assertEquals(3, scripts.refreshGroup(instance, 3, false));
        assertEquals(3, instance.getActiveSuiteId());
        assertEquals(0, instance.getTargetSuiteId());
    }
}
