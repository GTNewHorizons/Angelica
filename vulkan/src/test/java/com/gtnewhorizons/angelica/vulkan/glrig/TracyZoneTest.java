package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Need;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.glrig.RigTracy.Zone;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderingScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK12;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("vk-gl-rig-tracy")
@ExtendWith(GlRigFrameExtension.class)
class TracyZoneTest extends GlSuite {

    private static final Tracy.ZoneId Z_OUTER = Tracy.zoneId("outer");
    private static final Tracy.ZoneId Z_FIRST = Tracy.zoneId("first");
    private static final Tracy.ZoneId Z_SECOND = Tracy.zoneId("second");
    private static final Tracy.ZoneId Z_LAST = Tracy.zoneId("last");

    private static final int LARGE = 1024;
    private static final int TIME_POOL = 1;
    private static final int TIMES_PER_POOL = 256;

    private Draw.Target target;
    private Draw.Target other;
    private int program;

    @BeforeEach
    void setUp() {
        assertTrue(Tracy.ENABLED, "the task starts the rig without Tracy");
        require(Need.TIMESTAMPS);
        other = draw.target();
        target = draw.target();
        program = programs.color(Tex.WHITE);
        draw.fill();
    }

    private void use() {
        target.bind();
        GLSMPrograms.glUseProgram(program);
    }

    private static void requireTimesPerPass() {
        assumeTrue(GlRig.session().operation().queries.timesOnlyPasses(), "the driver has a time for each point in a pass");
    }

    private void drawElsewhere() {
        other.bind();
        draw.fill();
        target.bind();
    }

    private static void zone(Tracy.ZoneId zone, Runnable work) {
        Tracy.beginZone(zone);
        work.run();
        Tracy.endZone();
    }

    private static RenderingScope pass() {
        return GlRig.session().operation().scope;
    }

    private static Zone find(List<Zone> zones, String name) {
        return zones.stream().filter(z -> z.name().equals(name)).findFirst().orElseThrow();
    }

    private static void assertNested(List<Zone> zones) {
        final Zone outer = zones.getLast();
        long last = outer.start();
        for (Zone zone : zones.subList(0, zones.size() - 1)) {
            assertTrue(zone.start() >= last && zone.end() >= zone.start(), zones.toString());
            last = zone.end();
        }
        assertTrue(outer.end() >= last, zones.toString());
    }

    @Test
    void aSubmitInsideAZoneTakesNoTimeOfItsOwn() {
        final List<Zone> zones = RigTracy.timed(() -> zone(Z_OUTER, () -> {
            draw.fill();
            GLSMDraws.glFinish();
            draw.fill();
        }));
        assertEquals(List.of("outer"), zones.stream().map(Zone::name).toList());
        assertTrue(zones.getFirst().start() < zones.getFirst().end(), zones.toString());
    }

    @Test
    void zonesInsideAPassDoNotSplitIt() {
        requireTimesPerPass();
        final long[] pass = new long[2];
        final List<Zone> zones = RigTracy.timed(() -> zone(Z_OUTER, () -> {
            drawElsewhere();
            zone(Z_FIRST, () -> {
                draw.fill();
                pass[0] = pass().generation();
                draw.fill();
            });
            zone(Z_SECOND, draw::fill);
            pass[1] = pass().generation();
            assertTrue(pass().isOpen());
        }));
        assertEquals(pass[0], pass[1], "render passes");
        final Zone first = find(zones, "first");
        final Zone second = find(zones, "second");
        assertTrue(first.start() < first.end(), "the zone that was open when the pass began has its time: " + zones);
        assertEquals(second.start(), second.end(), "the pass has only one end");
        assertNested(zones);
    }

    @Test
    void zonesStayNestedOverSubmitsAndPassesThatEndInside() {
        for (int round = 0; round < 20; round++) {
            final List<Zone> zones = RigTracy.timed(() -> zone(Z_OUTER, () -> {
                draw.fill();
                zone(Z_FIRST, () -> {
                    draw.fill();
                    GLSMDraws.glFlush();
                });
                draw.fill();
                zone(Z_SECOND, () -> {
                    draw.fill();
                    GlRig.nextFrame();
                    use();
                    draw.fill();
                });
                zone(Z_LAST, () -> {
                    drawElsewhere();
                    draw.fill();
                });
            }));
            assertEquals(4, zones.size());
            assertNested(zones);
            assertTrue(find(zones, "last").start() < find(zones, "last").end(), zones.toString());
        }
    }

    @Test
    void zonesWithoutWorkBetweenThemShareOneTime() {
        requireTimesPerPass();
        final List<Zone> zones = RigTracy.timed(() -> zone(Z_OUTER, () -> {
            drawElsewhere();
            for (int i = 0; i < 100; i++) {
                zone(Z_FIRST, () -> {});
            }
            drawElsewhere();
        }));
        assertEquals(1L, zones.stream().filter(z -> z.name().equals("first")).flatMap(z -> List.of(z.start(), z.end()).stream()).distinct().count(), zones.toString());
    }

    private static int timesTaken() {
        final Object[] current = Reflect.get(GlRig.session().operation().queries, "current");
        return Reflect.get(current[TIME_POOL], "used");
    }

    private void assertTimed(Runnable work, boolean isPass) {
        final int[] taken = new int[1];
        final List<Zone> zones = RigTracy.timed(() -> zone(Z_OUTER, () -> {
            draw.fill();
            zone(Z_FIRST, () -> {
                taken[0] = -timesTaken();
                work.run();
            });
            taken[0] += timesTaken();
            zone(Z_LAST, () -> {});
            draw.fill();
        }));
        final Zone first = find(zones, "first");
        final Zone last = find(zones, "last");
        assertEquals(1, Math.floorMod(taken[0], TIMES_PER_POOL), "the end of the zone takes a time of its own");
        // After a copy, KosmicKrisp returns the previous timestamp again
        if (isPass || GlRig.device().caps().device().driverId() != VK12.VK_DRIVER_ID_MESA_KOSMICKRISP) assertTrue(first.start() < first.end(), zones.toString());
        assertEquals(first.end(), last.start(), "nothing between the two: " + zones);
        assertNested(zones);
    }

    @Test
    void imageCopiesClearsAndLoneClearPassesHaveTheirOwnTime() {
        requireTimesPerPass();
        final int large = tex.target(GL11.GL_RGBA8, LARGE, LARGE);
        final int second = tex.target(GL11.GL_RGBA8, LARGE, LARGE);
        final int twoViews = tex.fbo(GL30.GL_FRAMEBUFFER, Tex.C0, tex.target(GL21.GL_SRGB8_ALPHA8, LARGE, LARGE));
        use();
        assertTimed(() -> GLSMTextures.glCopyImageSubData(large, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, second, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, LARGE, LARGE, 1), false);
        assertTimed(() -> GLSMTextures.glClearTexImage(large, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null), false);
        assertTimed(() -> {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, twoViews);
            for (int i = 0; i < 4; i++) {
                if ((i & 1) == 0) GLSMEnable.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
                else GLSMEnable.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
                GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            }
            use();
        }, true);
    }

    @Test
    void aLostTimeIsTheLastOneAndNoErrorOfTheGame() {
        final int first = GlRig.backend().genQuery();
        final int second = GlRig.backend().genQuery();
        GlRig.backend().queryCounter(first);
        final long known = GlRig.backend().getQueryResult64(first);
        assertTrue(known > 0L);
        draw.fill();
        final long[] now = new long[1];
        final LongSupplier clock = () -> now[0] += TimeUnit.SECONDS.toNanos(10L);
        QueryRig.with("clock", clock, () -> QueryRig.withDriver((method, args, real) -> {
            if (!method.equals("read")) return real.call();
            real.call();
            Arrays.fill((long[]) args[3], 0L);
            return null;
        }, () -> {
            GlRig.backend().queryCounter(second);
            assertEquals(known, GlRig.backend().getQueryResult64(second));
            assertEquals(1, Failures.drain().size());
            assertTrue(GlRig.backend().isQueryResultAvailable(second), "a profiler that polls for it goes on");
        }));
        GlRig.backend().deleteQuery(first);
        GlRig.backend().deleteQuery(second);
    }
}
