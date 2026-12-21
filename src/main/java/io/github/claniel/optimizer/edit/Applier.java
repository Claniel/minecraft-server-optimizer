package io.github.claniel.optimizer.edit;

import io.github.claniel.optimizer.analyze.Finding;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Writes a confirmed plan, and puts a backup back. Both make a backup first. */
public final class Applier {
    private Applier() {
    }

    /** The result. {@code backup} is the backup that holds the files as they were before. */
    public record Outcome(boolean ok, String message, BackupStore.Manifest backup, List<String> files) {
    }

    public static Outcome apply(ChangePlanner.Plan plan, BackupStore store) {
        if (plan.empty()) {
            return new Outcome(false, "Nothing to change.", null, List.of());
        }
        List<BackupStore.Source> sources = new ArrayList<>();
        for (ChangePlanner.FileEdit e : plan.files()) {
            try {
                byte[] now = Files.readAllBytes(e.path());
                if (!Arrays.equals(now, e.before())) {
                    return new Outcome(false, e.file() + " changed since the preview. Nothing was written; run the "
                            + "apply command again.", null, List.of());
                }
                sources.add(new BackupStore.Source(e.file(), e.path(), now));
            } catch (IOException ex) {
                return new Outcome(false, "Could not read " + e.file() + ": " + ex.getMessage() + ". Nothing was written.",
                        null, List.of());
            }
        }
        List<String> ids = new ArrayList<>();
        for (Finding f : plan.findings()) {
            ids.add(f.id());
        }
        BackupStore.Manifest backup;
        try {
            backup = store.create("apply", "Before /advisor apply " + String.join(" ", ids), ids, sources);
        } catch (IOException ex) {
            return new Outcome(false, "Could not make the backup (" + ex.getMessage() + "). Nothing was written.",
                    null, List.of());
        }
        List<String> written = new ArrayList<>();
        List<String> after = new ArrayList<>();
        for (ChangePlanner.FileEdit e : plan.files()) {
            try {
                BackupStore.writeAtomically(e.path(), e.after());
                if (!Arrays.equals(Files.readAllBytes(e.path()), e.after())) {
                    throw new IOException("the file does not hold what was written");
                }
                written.add(e.file());
                after.add(BackupStore.sha256(e.after()));
            } catch (IOException ex) {
                String undo = restoreQuietly(store, backup);
                return new Outcome(false, "Writing " + e.file() + " failed (" + ex.getMessage() + "). " + undo,
                        backup, written);
            }
        }
        try {
            backup = store.recordAfter(backup, after);
        } catch (IOException ignored) {
            // The backup itself is complete; only the after hashes are missing.
        }
        return new Outcome(true, "Applied " + plan.changeCount() + " changes to " + written.size() + " files.",
                backup, written);
    }

    private static String restoreQuietly(BackupStore store, BackupStore.Manifest backup) {
        try {
            for (BackupStore.Entry e : backup.files()) {
                BackupStore.writeAtomically(store.target(e), store.bytes(backup, e));
            }
            return "All files were put back from backup " + backup.id() + ".";
        } catch (IOException ex) {
            return "Putting the files back failed too (" + ex.getMessage() + "); restore them from backup "
                    + backup.id() + " by hand.";
        }
    }

    /** One file of a rollback and whether it differs from the backup now. */
    public record RestoreItem(BackupStore.Entry entry, Path target, boolean differs, boolean editedSince) {
    }

    /** What a rollback would do. Fails when a backup copy is damaged. */
    public static List<RestoreItem> previewRestore(BackupStore store, BackupStore.Manifest m) throws IOException {
        List<RestoreItem> out = new ArrayList<>();
        for (BackupStore.Entry e : m.files()) {
            store.bytes(m, e);
            Path target = store.target(e);
            String now = Files.isRegularFile(target) ? BackupStore.sha256(Files.readAllBytes(target)) : "";
            boolean edited = e.sha256After() != null && !now.equals(e.sha256After()) && !now.equals(e.sha256());
            out.add(new RestoreItem(e, target, !now.equals(e.sha256()), edited));
        }
        return out;
    }

    public static Outcome restore(BackupStore store, BackupStore.Manifest m) {
        List<BackupStore.Source> current = new ArrayList<>();
        List<byte[]> saved = new ArrayList<>();
        try {
            for (BackupStore.Entry e : m.files()) {
                saved.add(store.bytes(m, e));
                Path target = store.target(e);
                if (Files.isRegularFile(target)) {
                    current.add(new BackupStore.Source(e.file(), target, Files.readAllBytes(target)));
                }
            }
        } catch (IOException ex) {
            return new Outcome(false, "Cannot roll back: " + ex.getMessage() + ". Nothing was written.", null, List.of());
        }
        BackupStore.Manifest safety;
        try {
            safety = store.create("before-rollback", "Made before restoring backup " + m.id(), m.findings(), current);
        } catch (IOException ex) {
            return new Outcome(false, "Could not back up the current files (" + ex.getMessage()
                    + "). Nothing was written.", null, List.of());
        }
        List<String> written = new ArrayList<>();
        for (int i = 0; i < m.files().size(); i++) {
            BackupStore.Entry e = m.files().get(i);
            try {
                Path target = store.target(e);
                BackupStore.writeAtomically(target, saved.get(i));
                if (!BackupStore.sha256(Files.readAllBytes(target)).equals(e.sha256())) {
                    throw new IOException("the restored file does not match the backup");
                }
                written.add(e.file());
            } catch (IOException ex) {
                return new Outcome(false, "Restoring " + e.file() + " failed (" + ex.getMessage() + "). The files as "
                        + "they were before this rollback are in backup " + safety.id() + ".", safety, written);
            }
        }
        return new Outcome(true, "Restored " + written.size() + " files from backup " + m.id()
                + ". They match the backup byte for byte.", safety, written);
    }
}
