package emu.grasscutter.game.gacha;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.game.Account;
import emu.grasscutter.game.player.Player;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ServerResourceFixture.class)
class ChronicleBannerTest {
    private static Player player() {
        return new Player() {
            @Override
            public Account getAccount() {
                return new Account();
            }
        };
    }

    private static GachaBanner banner(String json) {
        var banner = new Gson().fromJson(json, GachaBanner.class);
        banner.onLoad();
        return banner;
    }

    @Test
    void refreshingWithoutAnActiveLinkedWeaponBannerKeepsTheChartedWeapon() {
        var mixed = banner("""
                {"scheduleId":6666,"bannerType":"CHRONICLE","prefabPath":"mixed",
                 "rateUpItems5":[4147,11501]}
                """);
        var expired = banner("""
                {"scheduleId":5098,"bannerType":"WEAPON","prefabPath":"linked","endTime":99}
                """);
        for (var banners : List.of(List.of(mixed), List.of(mixed, expired))) {
            var player = player();
            var progress = player.getGachaInfo().getBannerInfo(mixed);
            progress.setWishItemId(11501);
            progress.setFailedChosenItemPulls(1);
            progress.setPity5(35);

            for (int refresh = 0; refresh < 2; refresh++) {
                var response = GachaSystem.createProto(player, banners, 100);
                assertEquals(1, response.getGachaInfoListCount());
                var info = response.getGachaInfoList(0);
                assertEquals(6666, info.getScheduleId());
                assertEquals(11501, info.getWishItemId());
                assertEquals(1, info.getWishProgress());
                assertEquals(11501, progress.getWishItemId());
                assertEquals(1, progress.getFailedChosenItemPulls());
                assertEquals(35, progress.getPity5());
                assertEquals(0, player.getGachaInfo().getChronicleWeaponBanner().getWishItemId());
            }
        }
    }

    @Test
    void activeLinkedWeaponBannerStillResolvesALegacyWeapon() {
        var linked = banner("""
                {"scheduleId":5098,"bannerType":"WEAPON","prefabPath":"linked","beginTime":100}
                """);
        var player = player();
        player.getGachaInfo().getChronicleBanner().setWishItemId(11501);

        var response = GachaSystem.createProto(player, List.of(linked), 100);
        assertEquals(1, response.getGachaInfoListCount());
        assertEquals(11501, response.getGachaInfoList(0).getWishItemId());
        assertEquals(11501, player.getGachaInfo().getChronicleWeaponBanner().getWishItemId());
    }

    @Test
    void morningWindOffersTheTwo73AvatarCardsForCharting() throws Exception {
        GachaBanner banner;
        try (var input = getClass().getResourceAsStream("/defaults/data/Banners.json")) {
            assertNotNull(input);
            var reader = new InputStreamReader(input, StandardCharsets.UTF_8);
            banner = Arrays.stream(new Gson().fromJson(reader, GachaBanner[].class))
                    .filter(b -> b.getScheduleId() == 6666)
                    .findFirst()
                    .orElseThrow();
        }
        banner.onLoad();
        var player = player();
        var progress = player.getGachaInfo().getBannerInfo(banner);
        // The wish protocol carries MaterialExcel card IDs, not the granted avatar IDs.
        for (int card : new int[] {4147, 4149}) {
            assertEquals(1, Arrays.stream(banner.getRateUpItems5()).filter(i -> i == card).count());
            assertTrue(banner.isValidEpitomizedWish(card));
            progress.setWishItemId(card);
            var info = banner.toProto(player);
            assertEquals(1, Collections.frequency(info.getDisplayUp5ItemListList(), card));
            assertEquals(1, Collections.frequency(info.getWishItemIdListList(), card));
            assertEquals(card, info.getWishItemId());
        }
        assertFalse(banner.isValidEpitomizedWish(10000147));
        assertFalse(banner.isValidEpitomizedWish(10000149));
    }
}
