package app.flecten.mobile;

import android.content.Context;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.UTF_8;

final class LocalGit {
    static synchronized File commands(Context context) throws IOException {
        File bin = new File(context.getFilesDir(), "bin");
        bin.mkdirs();
        for (String name : new String[]{"git", "bun"}) {
            Path target = new File(context.getApplicationInfo().nativeLibraryDir, "lib" + name + ".so").toPath();
            Path command = new File(bin, name).toPath();
            if (Files.isSymbolicLink(command) && Files.readSymbolicLink(command).equals(target)) continue;
            Path temp = Files.createSymbolicLink(bin.toPath().resolve(UUID.randomUUID().toString()), target);
            Files.move(temp, command, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        return bin;
    }

    static void environment(File bin, Map<String, String> env) {
        env.put("PATH", bin.getPath() + ":" + env.getOrDefault("PATH", "/system/bin"));
        env.put("GIT_EXEC_PATH", bin.getPath());
        env.put("GIT_TERMINAL_PROMPT", "0");
    }

    static void setup(Context context, File project, String author, String email) throws Exception {
        File bin = commands(context);
        File metadata = new File(project, ".git");
        if (Files.isSymbolicLink(metadata.toPath())) throw new IOException("Invalid .git path");
        if (!metadata.exists()) {
            run(bin, project, "init", "--template=", "-b", "main");
            Path exclude = metadata.toPath().resolve("info/exclude");
            Files.createDirectories(exclude.getParent());
            Files.write(exclude, ("/.flecten/\n/.liquid/\n/.flecten-migration/\n/flecten.config.json\n").getBytes(UTF_8),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
        run(bin, project, "config", "--local", "user.name", author);
        run(bin, project, "config", "--local", "user.email", email);
    }

    private static void run(File bin, File project, String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(new File(bin, "git").getPath());
        command.addAll(Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(command).directory(project).redirectErrorStream(true);
        environment(bin, builder.environment());
        builder.environment().put("HOME", bin.getParent());
        Process process = builder.start();
        try {
            process.getOutputStream().close();
            if (!process.waitFor(30, TimeUnit.SECONDS)) throw new IOException("Git timeout");
            if (process.exitValue() != 0) {
                byte[] data = new byte[2048];
                int n = process.getInputStream().read(data);
                throw new IOException(n > 0 ? new String(data, 0, n, UTF_8) : "Git failed");
            }
        } finally {
            if (process.isAlive()) process.destroyForcibly();
            process.getInputStream().close();
        }
    }
}
