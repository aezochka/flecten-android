package app.flecten.mobile;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import org.json.*;

final class Picker {
    private static final int IMPORT = 100, EXPORT = 101, ATTACH = 102;
    private final MainActivity host;
    private final Projects projects;
    private final ExecutorService io;
    private int id;
    private File current;

    Picker(MainActivity host, Projects projects, ExecutorService io) {
        this.host = host;
        this.projects = projects;
        this.io = io;
    }

    private void cancel() { host.reply(id, null, null); }

    void menu(int request, File active) {
        id = request;
        current = active;
        ArrayList<String> items = new ArrayList<>();
        items.add(host.label("Создать проект", "Create project"));
        items.add(host.label("Импортировать ZIP", "Import ZIP"));
        if (active != null) items.add(host.label("Сохранить ZIP", "Export ZIP"));
        if (active != null) items.add(host.label("Настроить локальный Git", "Set up local Git"));
        int offset = items.size();
        File[] dirs = new File(host.getFilesDir(), "projects").listFiles(file -> file.isDirectory() && !file.isHidden());
        if (dirs != null) for (File file : dirs) items.add(file.getName());
        new AlertDialog.Builder(host).setTitle(host.label("Проекты на телефоне", "Device projects"))
            .setItems(items.toArray(new String[0]), (dialog, index) -> {
                try {
                    if (index >= offset) host.select(id, projects.select(dirs[index - offset].getPath()), null);
                    else if (index == 0) create(null);
                    else if (index == 1) open("application/zip", IMPORT);
                    else if (index == 3) git(active);
                    else host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                        .putExtra(Intent.EXTRA_TITLE, active.getName() + ".zip"), EXPORT);
                } catch (Exception e) { error(e); }
            }).setOnCancelListener(d -> cancel()).show();
    }

    private void git(File project) {
        LinearLayout form = new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText author = new EditText(host);
        author.setHint(host.label("Имя автора", "Author name"));
        author.setSingleLine();
        EditText email = new EditText(host);
        email.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.setHint("Email");
        email.setSingleLine();
        form.addView(author);
        form.addView(email);
        new AlertDialog.Builder(host).setTitle("Git · " + project.getName())
            .setMessage(host.label("Создать репозиторий, если его ещё нет, и задать автора для коммитов этого проекта.",
                "Initialize a repository if needed and set the author of commits in this project."))
            .setView(form).setPositiveButton(android.R.string.ok, (dialog, button) -> {
                String name = author.getText().toString().trim();
                String address = email.getText().toString().trim();
                if (name.isEmpty() || !android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
                    error(new IOException(host.label("Укажите имя и почту", "Enter a name and email address")));
                    return;
                }
                io.execute(() -> {
                    try {
                        LocalGit.setup(host, projects.select(project.getPath()), name, address);
                        host.runOnUiThread(() -> {
                            host.notice(host.label("Git настроен", "Git configured"));
                            cancel();
                        });
                    } catch (Exception e) { host.runOnUiThread(() -> error(e)); }
                });
            }).setNegativeButton(android.R.string.cancel, (d, b) -> cancel())
            .setOnCancelListener(d -> cancel()).show();
    }

    void attach(int request) {
        id = request;
        open("*/*", ATTACH);
    }

    private void open(String mime, int code) {
        host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(mime), code);
    }

    private void error(Exception e) {
        host.notice(e.getMessage());
        cancel();
    }

    private void create(Uri uri) {
        EditText name = new EditText(host);
        name.setSingleLine();
        name.setHint(host.label("Название проекта", "Project name"));
        new AlertDialog.Builder(host).setTitle(name.getHint()).setView(name)
            .setPositiveButton(android.R.string.ok, (dialog, button) -> {
                String title = name.getText().toString().trim();
                io.execute(() -> {
                    try (InputStream stream = uri == null ? null : source(uri)) {
                        File project = projects.create(title, stream);
                        host.runOnUiThread(() -> host.select(id, project, null));
                    } catch (Exception e) { host.runOnUiThread(() -> error(e)); }
                });
            }).setNegativeButton(android.R.string.cancel, (d, b) -> cancel())
            .setOnCancelListener(d -> cancel()).show();
    }

    private InputStream source(Uri uri) throws IOException {
        InputStream input = host.getContentResolver().openInputStream(uri);
        if (input == null) throw new IOException("Cannot read document");
        return input;
    }

    void result(int request, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) { cancel(); return; }
        if (request == IMPORT) { create(uri); return; }
        io.execute(() -> {
            try {
                if (request == EXPORT) {
                    try (OutputStream out = host.getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new IOException("Cannot save ZIP");
                        projects.export(current, out);
                    }
                    host.runOnUiThread(() -> {
                        host.notice(host.label("ZIP сохранён", "ZIP saved"));
                        cancel();
                    });
                } else if (request == ATTACH) {
                    JSONArray result = new JSONArray().put(attachment(uri));
                    host.runOnUiThread(() -> host.reply(id, result, null));
                }
            } catch (Exception e) { host.runOnUiThread(() -> error(e)); }
        });
    }

    private JSONObject attachment(Uri uri) throws Exception {
        String name = "attachment";
        ContentResolver resolver = host.getContentResolver();
        try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) name = new File(c.getString(0)).getName();
        }
        if (name.equals("..") || name.equals(".") || name.isEmpty()) throw new IOException("Invalid filename");
        File temp = new File(host.getCacheDir(), UUID.randomUUID().toString());
        if (!temp.mkdir()) throw new IOException("Cannot create cache");
        File file = new File(temp, name);
        try (InputStream in = source(uri); OutputStream out = new FileOutputStream(file)) {
            Projects.copy(in, out, 10000000);
        }
        String mime = Objects.toString(resolver.getType(uri), "");
        String kind = mime.startsWith("image/") ? "image" : mime.equals("application/pdf") ? "pdf" :
            mime.startsWith("audio/") ? "audio" : mime.startsWith("text/") ? "text" : "file";
        return new JSONObject().put("name", name).put("path", file.getPath())
            .put("size", file.length()).put("kind", kind);
    }
}
