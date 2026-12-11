package dev.cloudflight;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ModInstallerParent {
    public static void main(String[] args) throws Exception {
        Path directory = Path.of(args[0]);
        var helper = HubModInstaller.launch(directory, Path.of(args[1]));
        Files.writeString(directory.resolve("helper-pid"), Long.toString(helper.pid()));
        System.in.read();
    }
}
