package app.flecten.mobile;

import java.io.*;
import java.util.zip.*;
import java.nio.file.*;

public final class ProjectsTest {
    private static InputStream makeZip(String name) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(data)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write("hello".getBytes());
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(".flecten/secrets.json"));
            zip.write("excluded".getBytes());
            zip.closeEntry();
        }
        return new ByteArrayInputStream(data.toByteArray());
    }
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("project-test").toFile();
        Projects projects = new Projects(root);
        File first = projects.create("Тест", makeZip("src/file.txt"));
        assert new File(first, "src/file.txt").length() == 5;
        assert !new File(first, ".flecten/secrets.json").exists();
        Files.createSymbolicLink(first.toPath().resolve("external"), root.toPath());
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        projects.export(first, data);
        File next = projects.create("Reopen", new ByteArrayInputStream(data.toByteArray()));
        assert new File(next, "src/file.txt").length() == 5;
        assert !new File(next, "external").exists();
        for (String invalid : new String[]{"../outside", "/absolute", "ok/../../other", "path\\escape"}) {
            try {
                projects.create("bad", makeZip(invalid));
                throw new AssertionError(invalid);
            } catch (IOException expected) {
                assert !projects.project("bad").exists();
            }
        }
        try (ZipFile apk = new ZipFile(args[0])) {
            Projects.unpack(apk.getInputStream(apk.getEntry("assets/runtime.zip")), root, true);
            assert new File(root, "agent.js").length() > 0;
            assert new File(root, "prompts/base.md").isFile();
        }
        System.out.println("ZIP round trip, exclusions, path validation and APK extraction passed.");
    }
}
