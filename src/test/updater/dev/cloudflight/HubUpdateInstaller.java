package dev.cloudflight;
import java.nio.file.Path;
/** Counts launches without starting any real installer. */
public class HubUpdateInstaller {public static int launches;static Process launch(Path plan){launches++;return null;}}
