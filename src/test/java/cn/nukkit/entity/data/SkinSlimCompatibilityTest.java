package cn.nukkit.entity.data;

import cn.nukkit.MockServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkinSlimCompatibilityTest {

    @BeforeAll
    static void init() {
        MockServer.init();
    }

    @Test
    void slimDetectionTracksCurrentSkinFields() {
        Skin armSize = new Skin();
        armSize.setArmSize("slim");
        assertTrue(armSize.isSlim());
        armSize.setArmSize("wide");
        assertFalse(armSize.isSlim());

        Skin skinId = new Skin();
        skinId.setSkinId("Standard_Alex");
        assertTrue(skinId.isSlim());
        skinId.setSkinId("Standard_Custom");
        assertFalse(skinId.isSlim());

        Skin patch = new Skin();
        patch.setSkinResourcePatch(Skin.GEOMETRY_CUSTOM_SLIM);
        assertTrue(patch.isSlim());
        assertTrue(patch.isLegacySlim);
        patch.setSkinResourcePatch(Skin.GEOMETRY_CUSTOM);
        assertFalse(patch.isSlim());
        assertFalse(patch.isLegacySlim);
    }

    @Test
    void slimDetectionClearsStaleLegacyFlagWhenGeometryChanges() {
        Skin skin = new Skin();
        skin.setGeometryName("geometry.humanoid.customSlim");
        assertTrue(skin.isSlim());
        assertTrue(skin.isLegacySlim);

        skin.setGeometryName("geometry.humanoid.custom");
        assertFalse(skin.isSlim());
        assertFalse(skin.isLegacySlim);

        skin.setGeometryName("geometry.humanoid.customSlim");
        skin.setSkinResourcePatch("{\"geometry\":{\"default\":\"geometry.humanoid.custom\"}}");
        assertFalse(skin.isSlim());
        assertFalse(skin.isLegacySlim);
    }

    @Test
    void slimDetectionAcceptsReformattedResourcePatch() {
        Skin skin = new Skin();
        skin.setSkinResourcePatch("{ \"geometry\" : { \"default\" : \"geometry.humanoid.customSlim\" } }");
        assertTrue(skin.isSlim());
        assertTrue(skin.isLegacySlim);

        skin.setSkinResourcePatch("{\"geometry\" : {\"default\" : \"geometry.humanoid.custom\"}}");
        assertFalse(skin.isSlim());
        assertFalse(skin.isLegacySlim);
    }

    @Test
    void legacyGeometryDetectionTracksGeometryChanges() {
        Skin skin = new Skin();
        skin.setGeometryData(Skin.STEVE_GEOMETRY_OLD);
        assertTrue(skin.isLegacyGeometry());

        skin.setGeometryData("  " + Skin.STEVE_GEOMETRY_OLD + "  ");
        assertTrue(skin.isLegacyGeometry());

        skin.setGeometryData(Skin.STEVE_GEOMETRY);
        assertFalse(skin.isLegacyGeometry());

        skin.setGeometryData(Skin.STEVE_GEOMETRY_OLD);
        assertTrue(skin.isLegacyGeometry());
    }
}
