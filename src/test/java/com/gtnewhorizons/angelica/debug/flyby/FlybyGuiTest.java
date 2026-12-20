package com.gtnewhorizons.angelica.debug.flyby;

import net.minecraft.util.EnumChatFormatting;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FlybyGuiTest {

    @Test
    void stepSplitsIntoVerbAndTextWithSpaces() {
        assertEquals("click", FlybyGui.verb("click Video Settings..."));
        assertEquals("Video Settings...", FlybyGui.text("click Video Settings..."));
        assertEquals("clipboard", FlybyGui.verb("clipboard"));
        assertEquals("", FlybyGui.text("clipboard"));
    }

    @Test
    void textMatchesExactlyAfterFormattingCodesAreStripped() {
        final List<String> labels = List.of(EnumChatFormatting.ITALIC + "Chunk Fade-In *", EnumChatFormatting.WHITE + "Apply", "Apply All");
        assertEquals(List.of(labels.get(1)), FlybyGui.matching(labels, Function.identity(), "Apply"));
        assertEquals(List.of(), FlybyGui.matching(labels, Function.identity(), "Chunk Fade-In"));
    }

    @Test
    void duplicateLabelsAreAllReturnedSoTheStepCanRefuse() {
        assertEquals(2, FlybyGui.matching(List.of("Done", "Done"), Function.identity(), "Done").size());
    }
}
