import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

public final class DesktopSetup {
    private static final String PLAY = "DABOIS-Client-Setup.jar";
    private static final String HOST = "DABOIS-Paper-Setup.jar";

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--verify")) {
            for (String file : List.of(PLAY, HOST)) launch(file, true);
            return;
        }
        var selection = new int[1];
        SwingUtilities.invokeAndWait(() -> {
            String[] options = {"Play", "Host a server", "Close"};
            selection[0] = JOptionPane.showOptionDialog(null, "What would you like to set up?", "DABOIS Setup",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        });
        String wizard = switch (selection[0]) {
            case 0 -> PLAY;
            case 1 -> HOST;
            default -> null;
        };
        if (wizard == null) return;

        try {
            launch(wizard, false);
        } catch (IOException error) {
            SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(null, error.getMessage(), "DABOIS Setup",
                    JOptionPane.ERROR_MESSAGE));
        }
    }

    private static void launch(String wizard, boolean verify) throws IOException, InterruptedException {
        Path jar = Files.createTempFile("dabois-setup-", ".jar");
        try (var source = DesktopSetup.class.getResourceAsStream("/payload/" + wizard)) {
            if (source == null) throw new IOException("The download is missing " + wizard + ".");
            Files.copy(source, jar, StandardCopyOption.REPLACE_EXISTING);
            String executable = System.getProperty("os.name").startsWith("Windows")
                    ? verify ? "java.exe" : "javaw.exe" : "java";
            Path java = Path.of(System.getProperty("java.home"), "bin", executable);
            var command = new java.util.ArrayList<>(List.of(java.toString(), "-jar", jar.toString()));
            if (verify) command.add("--verify");
            int status = new ProcessBuilder(command).inheritIO().start().waitFor();
            if (status != 0) throw new IOException(wizard + " exited with code " + status + ".");
        } finally {
            Files.deleteIfExists(jar);
        }
    }
}
