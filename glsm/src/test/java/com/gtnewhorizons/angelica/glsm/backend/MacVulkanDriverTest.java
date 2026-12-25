package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Bundle;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Driver;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Install;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Located;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MacVulkanDriverTest {

    private static final String PREFIX = "/com/gtnewhorizons/angelica/glsm/backend/";
    private static final Bundle PRESENT = new Bundle(PREFIX, "MacVulkanDriver.class", "BackendOptions.class", "MacVulkanDriver$Driver.class");
    private static final Bundle ABSENT = new Bundle(PREFIX, "MacVulkanDriver.class", null, "absent.dylib");
    private static final Install KK_SYSTEM = new Install("/kk/libvulkan.1.dylib", "/kk/icd.json");
    private static final Install MVK_SYSTEM = new Install("/mvk/libMoltenVK.dylib", null);

    private static List<String> describe(List<Located> located) {
        return located.stream().map(c -> c.driver() + " " + c.source()).toList();
    }

    private static List<String> order(Driver choice, boolean kosmicKrispSupported, Set<Driver> bundled, Map<Driver, Install> installed) {
        return describe(MacVulkanDriver.candidates(true, null, choice, kosmicKrispSupported, bundled::contains, installed::get));
    }

    @Test
    void candidatesPreferKosmicKrispAndJarOverSystem() {
        final Set<Driver> both = EnumSet.allOf(Driver.class);
        final Set<Driver> noJars = EnumSet.noneOf(Driver.class);
        final Map<Driver, Install> none = new EnumMap<>(Driver.class);
        final Map<Driver, Install> all = new EnumMap<>(Map.of(Driver.KOSMICKRISP, KK_SYSTEM, Driver.MOLTENVK, MVK_SYSTEM));

        assertEquals(List.of("KOSMICKRISP JAR", "MOLTENVK JAR"), order(null, true, both, none));
        assertEquals(List.of("KOSMICKRISP JAR", "KOSMICKRISP SYSTEM", "MOLTENVK JAR", "MOLTENVK SYSTEM"), order(null, true, both, all));
        assertEquals(List.of("KOSMICKRISP JAR", "MOLTENVK JAR", "MOLTENVK SYSTEM"), order(null, true, both, new EnumMap<>(Map.of(Driver.MOLTENVK, MVK_SYSTEM))));
        assertEquals(List.of("KOSMICKRISP SYSTEM", "MOLTENVK SYSTEM"), order(null, true, noJars, all));
        assertEquals(List.of("MOLTENVK JAR", "MOLTENVK SYSTEM"), order(null, false, both, all));
        assertEquals(List.of("MOLTENVK JAR"), order(Driver.MOLTENVK, true, both, none));
        assertEquals(List.of("KOSMICKRISP JAR", "KOSMICKRISP SYSTEM"), order(Driver.KOSMICKRISP, true, both, all));
        assertEquals(List.of("MOLTENVK JAR", "MOLTENVK SYSTEM"), order(Driver.KOSMICKRISP, false, both, all));
        assertEquals(List.of("MOLTENVK JAR"), order(Driver.KOSMICKRISP, false, both, none));
        assertEquals(List.of(), order(null, true, noJars, none));

        final Located system = MacVulkanDriver.candidates(true, null, null, true, noJars::contains, all::get).get(0);
        assertEquals(KK_SYSTEM.library(), system.library());
        assertEquals(KK_SYSTEM.icd(), system.icd());
    }

    @Test
    void envWinsAndNonMacHasNoCandidates() {
        final List<Located> env = MacVulkanDriver.candidates(true, "/env/lib.dylib", Driver.MOLTENVK, true, d -> true, d -> KK_SYSTEM);
        assertEquals(List.of(new Located(null, Source.ENV, "/env/lib.dylib", null)), env);
        assertEquals(List.of("MOLTENVK JAR"), describe(MacVulkanDriver.candidates(true, "", Driver.MOLTENVK, true, d -> true, d -> null)));
        assertEquals(List.of(), MacVulkanDriver.candidates(false, "/env/lib.dylib", null, true, d -> true, d -> KK_SYSTEM));
    }

    @Test
    void systemInstallNeedsEveryFile(@TempDir Path dir) throws IOException {
        final String lib = Files.createFile(dir.resolve("libvulkan.1.dylib")).toString();
        final String icd = dir.resolve("icd.json").toString();
        final String icdLib = dir.resolve("libvulkan_kosmickrisp.dylib").toString();
        assertTrue(new Install(lib, null).exists());
        assertFalse(new Install(lib, icd).exists());
        Files.createFile(dir.resolve("icd.json"));
        assertTrue(new Install(lib, icd).exists());
        assertFalse(new Install(lib, icd, icdLib).exists());
        Files.createFile(dir.resolve("libvulkan_kosmickrisp.dylib"));
        assertTrue(new Install(lib, icd, icdLib).exists());
    }

    @Test
    void jarIsExtractedOnceAndNotRewritten(@TempDir Path dir) {
        final File out = dir.resolve("natives").toFile();
        final Located candidate = new Located(Driver.KOSMICKRISP, Source.JAR, null, null);
        final Located first = MacVulkanDriver.resolve(candidate, PRESENT, out);
        final File library = new File(out, "MacVulkanDriver.class");
        assertEquals(new Located(Driver.KOSMICKRISP, Source.JAR, library.getAbsolutePath(), new File(out, "BackendOptions.class").getAbsolutePath()), first);
        assertEquals(3, out.list().length);
        assertTrue(library.setLastModified(1_000_000L));
        assertEquals(first, MacVulkanDriver.resolve(candidate, PRESENT, out));
        assertEquals(1_000_000L, library.lastModified());
        assertEquals(3, out.list().length);
    }

    @Test
    void changedFileIsRewritten(@TempDir Path dir) throws IOException {
        final File library = new File(dir.toFile(), "MacVulkanDriver.class");
        Files.write(library.toPath(), new byte[] { 1, 2, 3 });
        MacVulkanDriver.resolve(new Located(Driver.MOLTENVK, Source.JAR, null, null), PRESENT, dir.toFile());
        assertTrue(library.length() > 3);
    }

    @Test
    void failedExtractionResolvesToNull(@TempDir Path dir) throws IOException {
        final Located candidate = new Located(Driver.MOLTENVK, Source.JAR, null, null);
        final File notADirectory = Files.createFile(dir.resolve("blocker")).toFile();
        assertNull(MacVulkanDriver.resolve(candidate, PRESENT, new File(notADirectory, "natives")));
        assertNull(MacVulkanDriver.resolve(candidate, ABSENT, dir.toFile()));
    }

    @Test
    void failedJarExtractionFallsBackToTheNextCandidate(@TempDir Path dir) {
        final Located mvkSystem = new Located(Driver.MOLTENVK, Source.SYSTEM, MVK_SYSTEM.library(), MVK_SYSTEM.icd());
        final List<Located> candidates = List.of(new Located(Driver.KOSMICKRISP, Source.JAR, null, null), mvkSystem);
        assertEquals(mvkSystem, MacVulkanDriver.firstResolved(candidates, dir.toFile(), d -> d == Driver.KOSMICKRISP ? ABSENT : PRESENT));
        assertEquals(MacVulkanDriver.NONE, MacVulkanDriver.firstResolved(List.of(), dir.toFile(), d -> PRESENT));
    }

    @Test
    void envAndSystemResolveWithoutExtracting(@TempDir Path dir) {
        final File out = dir.resolve("natives").toFile();
        final Located env = new Located(null, Source.ENV, "/env/lib.dylib", null);
        final Located system = new Located(Driver.KOSMICKRISP, Source.SYSTEM, KK_SYSTEM.library(), KK_SYSTEM.icd());
        assertEquals(env, MacVulkanDriver.resolve(env, null, out));
        assertEquals(system, MacVulkanDriver.resolve(system, PRESENT, out));
        assertFalse(out.exists());
    }

    private static final Located WITH_ICD = new Located(Driver.KOSMICKRISP, Source.SYSTEM, KK_SYSTEM.library(), KK_SYSTEM.icd());

    @Test
    void exportsTheIcdWhenTheUserChoseNone() {
        assertEquals(KK_SYSTEM.icd(), MacVulkanDriver.icdToExport(WITH_ICD, null, ""));
    }

    @Test
    void keepsTheUsersDriverFiles() {
        assertNull(MacVulkanDriver.icdToExport(WITH_ICD, "mine.json", null));
    }

    @Test
    void keepsTheUsersIcdFilenames() {
        assertNull(MacVulkanDriver.icdToExport(WITH_ICD, null, "mine.json"));
    }

    @Test
    void archAndOsVersion() {
        assertEquals("arm64", MacVulkanDriver.archName("aarch64"));
        assertEquals("x64", MacVulkanDriver.archName("x86_64"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "26.1"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "26"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "27.0"));
        assertTrue(MacVulkanDriver.kosmicKrispSupported("arm64", "16.0"));
        assertFalse(MacVulkanDriver.kosmicKrispSupported("arm64", "15.7.2"));
        assertFalse(MacVulkanDriver.kosmicKrispSupported("x64", "26.1"));
        assertFalse(MacVulkanDriver.kosmicKrispSupported("arm64", ""));
    }
}
