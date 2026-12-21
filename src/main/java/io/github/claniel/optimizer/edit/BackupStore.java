package io.github.claniel.optimizer.edit;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import io.github.claniel.optimizer.scan.ServerLayout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Timestamped copies of every file the plugin changes, with a manifest that
 * records the SHA-256 of each file before and after, so a rollback can put
 * back the exact bytes and prove it did.
 */
public final class BackupStore {
    private static final DateTimeFormatter ID = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Pattern SAFE_ID = Pattern.compile("^[0-9]{8}-[0-9]{6}(-[0-9]{1,3})?$");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path dir;
    private final ServerLayout layout;
    private final Clock clock;

    /** One file in a backup. {@code path} is relative to the server folder. */
    public record Entry(String file, String path, String sha256, long size, String sha256After) {
    }

    /** What a backup holds and why it was made. kind: apply or before-rollback. */
    public record Manifest(String id, String created, String kind, String note, List<String> findings,
                           List<Entry> files) {
    }

    /** A file to back up: its name in the guide data and its bytes right now. */
    public record Source(String file, Path path, byte[] bytes) {
    }

    public BackupStore(Path dir, ServerLayout layout, Clock clock) {
        this.dir = dir;
        this.layout = layout;
        this.clock = clock;
    }

    public Path dir() {
        return dir;
    }

    public Manifest create(String kind, String note, List<String> findings, List<Source> sources) throws IOException {
        Files.createDirectories(dir);
        String base = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS).format(ID);
        String id = base;
        Path folder = dir.resolve(id);
        for (int n = 2; Files.exists(folder); n++) {
            id = base + "-" + n;
            folder = dir.resolve(id);
        }
        Path files = folder.resolve("files");
        Files.createDirectories(files);
        List<Entry> entries = new ArrayList<>();
        for (Source s : sources) {
            Path target = files.resolve(s.file()).normalize();
            if (!target.startsWith(files)) {
                throw new IOException("bad file name " + s.file());
            }
            Files.createDirectories(target.getParent());
            Files.write(target, s.bytes());
            if (!Arrays.equals(Files.readAllBytes(target), s.bytes())) {
                throw new IOException("the backup of " + s.file() + " does not match");
            }
            entries.add(new Entry(s.file(), layout.display(s.path()), sha256(s.bytes()), s.bytes().length, null));
        }
        Manifest m = new Manifest(id, Instant.now(clock).truncatedTo(ChronoUnit.SECONDS).toString(), kind, note,
                List.copyOf(findings), List.copyOf(entries));
        writeManifest(folder, m);
        return m;
    }

    /** Records the hashes after the change, so later checks can tell whether someone edited the files since. */
    public Manifest recordAfter(Manifest m, List<String> afterHashes) throws IOException {
        List<Entry> e = new ArrayList<>();
        for (int i = 0; i < m.files().size(); i++) {
            Entry x = m.files().get(i);
            e.add(new Entry(x.file(), x.path(), x.sha256(), x.size(), afterHashes.get(i)));
        }
        Manifest out = new Manifest(m.id(), m.created(), m.kind(), m.note(), m.findings(), List.copyOf(e));
        writeManifest(dir.resolve(m.id()), out);
        return out;
    }

    private static void writeManifest(Path folder, Manifest m) throws IOException {
        Path tmp = folder.resolve("manifest.json.tmp");
        Files.writeString(tmp, GSON.toJson(m) + "\n", StandardCharsets.UTF_8);
        move(tmp, folder.resolve("manifest.json"));
    }

    /** All backups, newest first. Folders without a readable manifest are skipped. */
    public List<Manifest> list() throws IOException {
        List<Manifest> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                if (Files.isDirectory(p) && SAFE_ID.matcher(p.getFileName().toString()).matches()) {
                    read(p).ifPresent(out::add);
                }
            }
        }
        out.sort(Comparator.comparing(Manifest::created).thenComparing(Manifest::id).reversed());
        return out;
    }

    public Optional<Manifest> get(String id) throws IOException {
        if (id == null || !SAFE_ID.matcher(id).matches()) {
            return Optional.empty();
        }
        Path p = dir.resolve(id);
        return Files.isDirectory(p) ? read(p) : Optional.empty();
    }

    private static Optional<Manifest> read(Path folder) throws IOException {
        Path f = folder.resolve("manifest.json");
        if (!Files.isRegularFile(f)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Manifest.class));
        } catch (JsonSyntaxException e) {
            return Optional.empty();
        }
    }

    /** The saved bytes of one file. Fails when they no longer match the manifest. */
    public byte[] bytes(Manifest m, Entry e) throws IOException {
        Path files = dir.resolve(m.id()).resolve("files");
        Path f = files.resolve(e.file()).normalize();
        if (!f.startsWith(files)) {
            throw new IOException("bad file name in the manifest");
        }
        byte[] b = Files.readAllBytes(f);
        if (!sha256(b).equals(e.sha256())) {
            throw new IOException("the backup copy of " + e.file() + " was changed since it was made");
        }
        return b;
    }

    /** Where a backed up file goes back to. Must be inside the server folder. */
    public Path target(Entry e) throws IOException {
        Path p = layout.root().resolve(e.path()).normalize();
        if (!layout.inside(p)) {
            throw new IOException(e.path() + " is outside the server folder");
        }
        return p;
    }

    public static String sha256(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Replaces a file's content in one step: writes a temporary file next to
     * it and moves it over the old one, keeping the old file's permissions.
     */
    public static void writeAtomically(Path target, byte[] bytes) throws IOException {
        Path tmp = target.resolveSibling("." + target.getFileName() + ".optimizer.tmp");
        Files.write(tmp, bytes);
        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(target, LinkOption.NOFOLLOW_LINKS);
            Files.setPosixFilePermissions(tmp, perms);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Not a POSIX file system: the default permissions are fine.
        }
        move(tmp, target);
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
