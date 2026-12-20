package com.gtnewhorizons.angelica.glsm.backend;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

public final class NativeExtract {

    private NativeExtract() {}

    public static void extractIfChanged(Class<?> owner, String resource, File target) throws IOException {
        final byte[] bytes;
        try (InputStream in = owner.getResourceAsStream(resource)) {
            if (in == null) throw new FileNotFoundException(resource + " missing from the jar");
            bytes = in.readAllBytes();
        }
        if (target.isFile() && target.length() == bytes.length && Arrays.equals(Files.readAllBytes(target.toPath()), bytes)) return;

        final File dir = target.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        final File tmp = File.createTempFile(target.getName(), ".tmp", dir);
        try {
            Files.write(tmp.toPath(), bytes);
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
    }
}
