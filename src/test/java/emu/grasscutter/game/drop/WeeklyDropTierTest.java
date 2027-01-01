package emu.grasscutter.game.drop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import emu.grasscutter.utils.JsonUtils;
import java.util.List;
import org.junit.jupiter.api.Test;

final class WeeklyDropTierTest {
    private static ChestDropData row(int source, int min, int root) {
        return JsonUtils.decode(
                """
                {"sourceType":%d,"minLevel":%d,"dropId":%d}
                """.formatted(source, min, root), ChestDropData.class);
    }

    @Test
    void mixedSourcesUseOnlyTheHighestApplicableWeeklyTier() {
        var rows = List.<BaseDropData>of(row(35, 90, 8), row(34, 80, 7), row(35, 70, 5));
        assertEquals(0, DropSystem.weeklyRootAtLevel(rows, 60));
        assertEquals(5, DropSystem.weeklyRootAtLevel(rows, 80));
        assertEquals(8, DropSystem.weeklyRootAtLevel(rows, 90));
    }

    @Test
    void conflictingRowsInvalidateOnlyTheirTier() {
        var low = row(35, 60, 2);
        var conflict = row(35, 60, 3);
        var higher = row(35, 70, 4);
        assertEquals(2, DropSystem.weeklyRootAtLevel(List.of(low, low), 60));
        assertEquals(0, DropSystem.weeklyRootAtLevel(List.of(low, conflict, low), 60));
        assertEquals(4, DropSystem.weeklyRootAtLevel(List.of(low, conflict, higher), 70));
        assertEquals(4, DropSystem.weeklyRootAtLevel(List.of(higher, conflict, low), 70));
    }
}
