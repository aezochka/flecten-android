package app.flecten.mobile;

import android.content.Context;
import java.io.*;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Agent implements AutoCloseable {
    private final ExecutorService queue = Executors.newSingleThreadExecutor();
    private final Consumer<String> failure;
    private Process child;
    private Writer input;
    private volatile boolean closed;

    Agent(Context context, File project, boolean scratch, String removed, Consumer<String> events, Consumer<String> failure) {
        this.failure = failure;
        queue.execute(() -> {
            try {
                File home = context.getFilesDir();
                File runtime = new File(context.getCodeCacheDir(), "runtime");
                File profile = new File(home, "profile");
                profile.mkdirs();
                runtime.mkdirs();
                try (InputStream assets = context.getAssets().open("runtime.zip")) {
                    Projects.unpack(assets, runtime, true);
                }
                File bun = new File(context.getApplicationInfo().nativeLibraryDir, "libbun.so");
                ProcessBuilder builder = new ProcessBuilder(bun.getPath(), "run", new File(runtime, "agent.js").getPath());
                builder.directory(runtime);
                Map<String,String> env = builder.environment();
                LocalGit.environment(LocalGit.commands(context), env);
                env.put("HOME", home.getPath());
                env.put("TMPDIR", context.getCacheDir().getPath());
                env.put("SHELL", "/system/bin/sh");
                if (removed != null) env.put("FLECTEN_REMOVE", removed);
                env.put("FLECTEN_CWD", project.getPath());
                env.put("FLECTEN_PROFILE", profile.getPath());
                env.put("FLECTEN_ANDROID", "1");
                env.put("FLECTEN_PROJECTLESS", scratch ? "1" : "0");
                env.put("FLECTEN_PROMPTS_DIR", new File(runtime,"prompts").getPath());
                env.put("FLECTEN_SECRET_BACKEND", "file");
                env.put("BUN_FEATURE_FLAG_NO_ORPHANS", "1");
                env.put("DO_NOT_TRACK", "1");
                if (closed) return;
                child = builder.start();
                input = new BufferedWriter(new OutputStreamWriter(child.getOutputStream(), UTF_8));
                new Thread(() -> {
                    try (InputStream errors = child.getErrorStream()) {
                        byte[] discard = new byte[4096];
                        while (errors.read(discard) != -1) { /* Never log provider data. */ }
                    } catch (IOException ignored) {}
                }, "agent-stderr").start();
                new Thread(() -> {
                    try (BufferedReader out = new BufferedReader(new InputStreamReader(child.getInputStream(), UTF_8))) {
                        String line;
                        while (!closed && (line = out.readLine()) != null) events.accept(line);
                        if (!closed) failure.accept("Bun (" + child.waitFor() + ")");
                    } catch (Exception e) { fail(e); }
                }, "agent-stdout").start();
            } catch (Exception e) { fail(e); }
        });
    }

    private void fail(Exception e) {
        if (!closed) failure.accept(e.toString());
    }

    void send(String line) {
        if (closed) return;
        queue.execute(() -> {
            if (closed || input == null) return;
            try {
                input.write(line);
                input.write('\n');
                input.flush();
            } catch (IOException e) { fail(e); }
        });
    }

    public void close() {
        if (closed) return;
        closed = true;
        queue.execute(() -> {
            if (child == null) return;
            try {
                input.close();
                if (!child.waitFor(4, TimeUnit.SECONDS)) child.destroyForcibly();
            } catch (Exception e) { child.destroyForcibly(); }
        });
        queue.shutdown();
    }
}
