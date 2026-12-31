package com.gtnewhorizons.angelica.vulkan.gl;

import java.util.concurrent.Executor;

public interface GameWindow {

    int width();

    int height();

    Executor thread();

    void pumpMessages();

    Object drawable();
}
