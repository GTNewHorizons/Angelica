package net.coderbot.iris.gui.element;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.iris.Iris;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class ShaderPackSelectionListTest {

    private static final int TOP = 32;
    private static final int BOTTOM = 232;

    @TempDir
    Path dir;

    private final List<ShaderPackSelectionList> opened = new ArrayList<>();
    private Map<String, Object> savedBlackboard;
    private Object savedMinecraft, savedLocale, savedConfig, savedDirectory, savedManager;
    private Minecraft minecraft;
    private ShaderPackScreen screen;

    @BeforeEach
    void setUp() throws IOException {
        savedBlackboard = Launch.blackboard;
        savedMinecraft = Reflect.getStatic(Minecraft.class, "theMinecraft");
        savedLocale = Reflect.getStatic(I18n.class, "i18nLocale");
        savedConfig = Reflect.getStatic(Iris.class, "irisConfig");
        savedDirectory = Reflect.getStatic(Iris.class, "shaderpacksDirectory");
        savedManager = Reflect.getStatic(Iris.class, "shaderpacksDirectoryManager");

        if (savedBlackboard == null) Launch.blackboard = new HashMap<>();
        minecraft = mock(Minecraft.class);
        Reflect.setStatic(Minecraft.class, "theMinecraft", minecraft);
        Reflect.setStatic(I18n.class, "i18nLocale", new Locale());
        final IrisConfig config = new IrisConfig(dir.resolve("iris.properties"));
        config.setShaderPackName("pack20");
        Reflect.setStatic(Iris.class, "irisConfig", config);
        Reflect.setStatic(Iris.class, "shaderpacksDirectory", Files.createDirectory(dir.resolve("shaderpacks")));
        Reflect.setStatic(Iris.class, "shaderpacksDirectoryManager", null);
        screen = Reflect.allocate(ShaderPackScreen.class);
        for (int i = 10; i < 50; i++) addPack("pack" + i);
    }

    @AfterEach
    void tearDown() throws IOException {
        for (ShaderPackSelectionList list : opened) list.close();
        Launch.blackboard = savedBlackboard;
        Reflect.setStatic(Minecraft.class, "theMinecraft", savedMinecraft);
        Reflect.setStatic(I18n.class, "i18nLocale", savedLocale);
        Reflect.setStatic(Iris.class, "irisConfig", savedConfig);
        Reflect.setStatic(Iris.class, "shaderpacksDirectory", savedDirectory);
        Reflect.setStatic(Iris.class, "shaderpacksDirectoryManager", savedManager);
    }

    private static void addPack(String name) throws IOException {
        Files.createDirectories(Iris.getShaderpacksDirectory().resolve(name).resolve("shaders"));
    }

    private static void deletePack(String name) throws IOException {
        final Path pack = Iris.getShaderpacksDirectory().resolve(name);
        Files.delete(pack.resolve("shaders"));
        Files.delete(pack);
    }

    private ShaderPackSelectionList open(ShaderPackSelectionList previous) {
        final ShaderPackSelectionList list = new ShaderPackSelectionList(screen, minecraft, 400, 300, TOP, BOTTOM, 0, 400, previous);
        opened.add(list);
        return list;
    }

    private static void assertHighlighted(String name, ShaderPackSelectionList list) {
        assertEquals(name, list.getSelected().getPackName());
        assertTrue(list.isSelected(list.indexOf(name)));
    }

    @Test
    void openingCentersTheConfiguredPack() {
        final ShaderPackSelectionList list = open(null);
        assertHighlighted("pack20", list);
        final int rowCenter = list.indexOf("pack20") * list.slotHeight + list.headerPadding + list.slotHeight / 2;
        assertEquals(rowCenter - (BOTTOM - TOP) / 2, list.getAmountScrolled());
    }

    @Test
    void addingAPackKeepsScrollAndHighlight() throws IOException {
        final ShaderPackSelectionList list = open(null);
        list.select("pack45");
        list.amountScrolled = 415.0f;
        addPack("pack99");
        list.refresh();
        assertTrue(list.indexOf("pack99") > 0);
        assertEquals(415.0f, list.amountScrolled);
        assertHighlighted("pack45", list);
        assertEquals("pack20", list.getApplied().getPackName());
    }

    @Test
    void deletingTheHighlightedPackFallsBackToTheConfiguredOneThenToNothing() throws IOException {
        final ShaderPackSelectionList list = open(null);
        list.select("pack45");
        deletePack("pack45");
        list.refresh();
        assertHighlighted("pack20", list);
        deletePack("pack20");
        list.refresh();
        assertNull(list.getSelected());
    }

    @Test
    void rebuildingTheListKeepsScrollHighlightAndTheEnableToggle() {
        final ShaderPackSelectionList list = open(null);
        list.select("pack45");
        list.amountScrolled = 415.0f;
        list.getTopButtonRow().setShadersEnabled(false);
        final ShaderPackSelectionList rebuilt = open(list);
        assertEquals(415.0f, rebuilt.amountScrolled);
        assertHighlighted("pack45", rebuilt);
        assertFalse(rebuilt.getTopButtonRow().shadersEnabled);
    }

    @Test
    void halfCopiedZipIsNotAPack() throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("shaders/"));
        }
        final Path pack = Iris.getShaderpacksDirectory().resolve("copying.zip");
        Files.write(pack, Arrays.copyOf(bytes.toByteArray(), bytes.size() / 2));
        assertFalse(Iris.isValidShaderpack(pack));
        Files.write(pack, bytes.toByteArray());
        assertTrue(Iris.isValidShaderpack(pack));
    }
}
