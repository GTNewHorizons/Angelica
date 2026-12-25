package com.gtnewhorizons.angelica.gpu;

public final class GpuDeviceLostError extends Error {

    public GpuDeviceLostError(String operation, String detail) {
        super("GPU device lost during " + operation + ": " + detail
            + ". A lost device cannot be recovered, so the game cannot continue. Please report this at "
            + "https://github.com/GTNewHorizons/Angelica/issues and attach your full log file (logs/fml-client-latest.log)");
    }
}
