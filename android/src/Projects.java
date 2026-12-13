package app.flecten.mobile;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import java.util.zip.*;

final class Projects {
    private static final long LIMIT = 128L * 1024 * 1024;
    private static final int COUNT = 10000;
    private final File root;

    Projects(File home) {
        root = new File(home, "projects");
        root.mkdirs();
    }

    File project(String name) throws IOException {
        if (name.isEmpty() || name.length() > 80 || name.startsWith(".") || name.contains("/")
                || name.contains("\\") || name.contains("\0")) throw new IOException("Invalid project name");
        File file = new File(root, name);
        if (!file.equals(file.getCanonicalFile())) throw new IOException("Invalid project path");
        return file;
    }

    File select(String path) throws IOException {
        File dir = project(new File(path).getName());
        if (!dir.getPath().equals(path) || !dir.isDirectory()) throw new IOException("Invalid project");
        return dir;
    }

    File create(String name, InputStream archive) throws IOException {
        File result = project(name);
        File temp = new File(root, "." + UUID.randomUUID());
        if (result.exists() || !temp.mkdir()) throw new IOException("Cannot create " + name);
        try {
            if (archive != null) unpack(archive, temp, false);
            Files.move(temp.toPath(), result.toPath());
            return result;
        } finally {
            if (temp.exists()) clear(temp);
        }
    }

    private static void clear(File file) {
        File[] children = file.listFiles();
        if (children != null && !Files.isSymbolicLink(file.toPath()))
            for (File child : children) clear(child);
        file.delete();
    }

    private static boolean internal(String name) {
        return name.equals(".flecten") || name.equals(".liquid") || name.equals(".flecten-migration")
            || name.equals("flecten.config.json") || name.equals(".git");
    }

    static void unpack(InputStream source, File dir, boolean runtime) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(source))) {
            long remaining = LIMIT;
            int count = 0, files = 0;
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (++count > COUNT || name.length() > 1024 || name.startsWith("/") || name.contains("\\"))
                    throw new IOException("Invalid ZIP entry");
                String[] parts = name.split("/");
                if (parts.length > 64) throw new IOException("ZIP depth exceeded");
                boolean skip = false;
                for (String part : parts) {
                    if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException("Invalid path");
                    if (!runtime && internal(part)) skip = true;
                }
                File file = new File(dir, name);
                if (!file.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator))
                    throw new IOException("Invalid ZIP path");
                if (skip || entry.isDirectory()) {
                    remaining -= copy(zip, null, remaining);
                    continue;
                }
                file.getParentFile().mkdirs();
                try (OutputStream out = Files.newOutputStream(file.toPath(), StandardOpenOption.WRITE,
                        runtime ? StandardOpenOption.CREATE : StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                    remaining -= copy(zip, out, remaining);
                    files++;
                }
            }
            if (files == 0) throw new IOException("Empty or invalid ZIP");
        }
    }

    static long copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buf = new byte[16384];
        long size = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            if ((size += n) > limit) throw new IOException("File size limit exceeded");
            if (out != null) out.write(buf, 0, n);
        }
        return size;
    }

    void export(File project, OutputStream target) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(target))) {
            writeTree(select(project.getPath()), "", zip, new long[]{COUNT, LIMIT}, 0);
        }
    }

    private void writeTree(File parent, String prefix, ZipOutputStream zip, long[] budget, int depth) throws IOException {
        File[] children = parent.listFiles();
        if (depth > 64 || children == null) throw new IOException("Cannot read project");
        for (File file : children) {
            String name = file.getName();
            if (internal(name) || name.contains("\\") || Files.isSymbolicLink(file.toPath())) continue;
            if (--budget[0] < 0) throw new IOException("Too many files");
            if (file.isDirectory()) writeTree(file, prefix + name + "/", zip, budget, depth + 1);
            else if (file.isFile()) {
                zip.putNextEntry(new ZipEntry(prefix + name));
                try (InputStream in = Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    budget[1] -= copy(in, zip, budget[1]);
                }
                zip.closeEntry();
            }
        }
    }
}
