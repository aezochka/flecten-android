package app.flecten.mobile;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class MainActivity extends Activity {
    private static final String ORIGIN = "https://appassets.androidplatform.net";
    private static final String URL = ORIGIN + "/index.html";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private WebView web;
    private static final int MIC = 11;
    private PermissionRequest microphone;
    private WebMessagePort port;
    private Agent agent;
    private File current;
    private Projects projects;
    private String removed, pending;
    private final Set<String> commands = new HashSet<>();
    private boolean ru, failed;
    private int generation;
    private Picker picker;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ru = Locale.getDefault().getLanguage().equals("ru");
        projects = new Projects(getFilesDir());
        picker = new Picker(this, projects, io);
        String selected = getPreferences(0).getString("project", null);
        try {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            try (InputStream source = getAssets().open("agent-commands.json")) {
                Projects.copy(source, data, 65536);
            }
            JSONArray list = new JSONArray(data.toString("UTF-8"));
            for (int i = 0; i < list.length(); i++) commands.add(list.getString(i));
            if (selected != null) current = projects.select(selected);
        } catch (Exception e) { notice(e.toString()); }
        web = new WebView(this);
        web.setBackgroundColor(0xff121212);
        FrameLayout layout = new FrameLayout(this);
        layout.addView(web);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            layout.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets edges = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.ime() | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return android.view.WindowInsets.CONSUMED;
            });
        }
        setContentView(layout);
        WebSettings settings = web.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                Uri origin = request.getOrigin();
                if (microphone != null || !URL.equals(web.getUrl())
                        || !ORIGIN.equals(origin.getScheme() + "://" + origin.getAuthority())
                        || !Arrays.equals(request.getResources(), new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE})) {
                    request.deny();
                    return;
                }
                microphone = request;
                String audio = android.Manifest.permission.RECORD_AUDIO;
                if (checkSelfPermission(audio) == android.content.pm.PackageManager.PERMISSION_GRANTED) grantMic(true);
                else requestPermissions(new String[]{audio}, MIC);
            }
            @Override public void onPermissionRequestCanceled(PermissionRequest request) {
                if (request == microphone) microphone = null;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest r) {
                Uri uri = r.getUrl();
                String path = uri.getPath();
                if (ORIGIN.equals(uri.getScheme() + "://" + uri.getAuthority()) && path != null
                        && !path.contains("..") && !path.contains("\\") && r.getMethod().equals("GET")) {
                    try {
                        InputStream stream = getAssets().open("ui" + path);
                        return new WebResourceResponse(mime(path), null, stream);
                    } catch (IOException ignored) {}
                }
                return new WebResourceResponse("text/plain", "UTF-8", 404, "Missing",
                        Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView w, String url) {
                if (!URL.equals(url) || port != null || !URL.equals(w.getUrl())) return;
                WebMessagePort[] pair = w.createWebMessageChannel();
                port = pair[0];
                port.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
                    @Override public void onMessage(WebMessagePort channel, WebMessage message) {
                        if (pair[0] == port) receive(message.getData());
                    }
                });
                w.postWebMessage(new WebMessage("flecten.android", new WebMessagePort[]{pair[1]}), Uri.parse(ORIGIN));
                startAgent();
            }
        });
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::onBackPressed);
        web.loadUrl(URL);
    }

    private void grantMic(boolean granted) {
        PermissionRequest pendingRequest = microphone;
        microphone = null;
        if (pendingRequest == null) return;
        if (granted && URL.equals(web.getUrl()) && !isDestroyed())
            pendingRequest.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
        else pendingRequest.deny();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == MIC) grantMic(grants.length == 1 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
    }

    private static String mime(String path) {
        String ext = MimeTypeMap.getFileExtensionFromUrl(path);
        if ("js".equals(ext) || "mjs".equals(ext)) return "text/javascript";
        if ("woff2".equals(ext)) return "font/woff2";
        if ("wasm".equals(ext)) return "application/wasm";
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return type == null ? "application/octet-stream" : type;
    }

    private void startAgent() {
        int token = ++generation;
        failed = false;
        File cwd = current == null ? new File(getFilesDir(), "profile/projectless") : current;
        cwd.mkdirs();
        agent = new Agent(this, cwd, current == null, removed, line -> runOnUiThread(() -> {
            if (generation != token || port == null) return;
            port.postMessage(new WebMessage(line));
            if (pending != null) {
                try {
                    if ("status".equals(new JSONObject(line).optString("type"))) {
                        port.postMessage(new WebMessage(new JSONObject().put("type","session.open").put("id",pending).toString()));
                        pending = null;
                    }
                } catch (JSONException ignored) {}
            }
        }), reason -> runOnUiThread(() -> {
            if (generation != token || failed || isDestroyed()) return;
            failed = true;
            new AlertDialog.Builder(this).setTitle(label("Агент остановлен", "Agent stopped"))
                .setMessage(reason).setPositiveButton(label("Перезапустить", "Restart"), (dialog, id) -> reload())
                .setNegativeButton(android.R.string.cancel, null).show();
        }));
        removed = null;
    }

    private void receive(String data) {
        int id = 0;
        try {
            if (data == null || data.getBytes(UTF_8).length > 4194304) return;
            JSONObject request = new JSONObject(data);
            id = request.optInt("id");
            switch (request.getString("method")) {
                case "agent":
                    JSONObject command = request.getJSONObject("value");
                    if (commands.contains(command.getString("type"))) agent.send(command.toString());
                    return;
                case "locale": ru = "ru".equals(request.getString("value")); return;
                case "external":
                    Uri uri = Uri.parse(request.getString("value"));
                    if (!"https".equals(uri.getScheme()) || uri.getHost() == null) throw new IOException("HTTPS only");
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    break;
                case "projects": picker.menu(id, current); return;
                case "files": picker.attach(id); return;
                case "remove":
                    File old = projects.select(request.getString("value"));
                    removed = old.getPath();
                    select(id, old.equals(current) ? null : current, null);
                    return;
                case "select":
                    JSONObject target = request.getJSONObject("value");
                    select(id, target.isNull("path") ? null : projects.select(target.getString("path")),
                        target.optString("sessionId", null));
                    return;
                default: throw new IOException("Unknown method");
            }
            reply(id, null, null);
        } catch (Exception e) { reply(id, null, e.toString()); }
    }

    void select(int id, File project, String sessionId) {
        current = project;
        String path = project == null ? null : project.getPath();
        getPreferences(0).edit().putString("project", path).apply();
        reply(id, path, null);
        pending = sessionId;
        reload();
    }

    private void reload() {
        grantMic(false);
        generation++;
        if (agent != null) agent.close();
        if (port != null) port.close();
        port = null;
        web.reload();
    }

    void reply(int id, Object value, String error) {
        if (port == null) return;
        try {
            JSONObject result = new JSONObject().put("androidReply", id).put("value", value == null ? JSONObject.NULL : value);
            if (error != null) result.put("error", error);
            port.postMessage(new WebMessage(result.toString()));
        } catch (JSONException e) { notice(e.toString()); }
    }

    String label(String russian, String english) { return ru ? russian : english; }
    void notice(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        picker.result(request, result == RESULT_OK && data != null ? data.getData() : null);
    }
    @Override public void onBackPressed() {
        web.evaluateJavascript("window.mobileBack?.() === true", result -> {
            if (!"true".equals(result)) moveTaskToBack(true);
        });
    }
    @Override protected void onDestroy() {
        grantMic(false);
        generation++;
        io.shutdownNow();
        if (port != null) port.close();
        port = null;
        if (agent != null) agent.close();
        web.destroy();
        super.onDestroy();
    }
}
