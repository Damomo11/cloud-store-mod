package dev.cloudflight;

import java.nio.file.Files;
import java.nio.file.Path;

/** Test JVM representing a running client; no Minecraft classes or shutdown callback. */
public final class UpdateInstallerLauncher {
    public static void main(String[] args) throws Exception {
        Process helper = HubUpdateInstaller.launch(Path.of(args[0]));
        Files.writeString(Path.of(args[1]), Long.toString(helper.pid()));
        Thread.sleep(60_000);
    }
}
