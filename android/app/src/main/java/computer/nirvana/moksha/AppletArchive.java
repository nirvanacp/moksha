package computer.nirvana.moksha;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Finds built applets in a zip or a folder the user picked: {@code applet-<id>.bundle.json} with
 * its {@code applet-<id>.release.json}, at the top, under {@code published/}, or one folder down
 * (and its {@code published/}). Only those files are copied out, into a scratch folder; nothing
 * is unpacked anywhere else.
 *
 * <p>A zip is read as a stream under fixed limits: at most {@link #MAX_ENTRIES} entries,
 * {@link #MAX_UNCOMPRESSED} bytes unpacked, a compression ratio of at most {@link #MAX_RATIO} and
 * {@link #MAX_DEPTH} folders deep. Names with {@code ..} or a leading {@code /}, nested zips,
 * {@code __MACOSX} and dotfiles are skipped. A folder is listed, not walked: only the places a
 * build can be. Runs on a background thread.
 */
final class AppletArchive {
    private AppletArchive() {}

    static final long MAX_UNCOMPRESSED = 50L * 1024 * 1024;
    static final int MAX_ENTRIES = 2000;
    static final int MAX_RATIO = 100;
    static final int MAX_DEPTH = 4;
    /** Ratios are only meaningful past this much data: a small JSON file may compress very well. */
    private static final long RATIO_FLOOR = 1024 * 1024;

    static final String SOURCE_ONLY = "This is the applet's source. Build it first with `node node_modules/@moksha/cli/bin/moksha.mjs applet build .`, "
        + "then add the folder or the published files.";

    private static final Pattern BUNDLE = Pattern.compile("applet-([A-Za-z0-9._-]+)\\.bundle\\.json");
    private static final Pattern RELEASE = Pattern.compile("applet-([A-Za-z0-9._-]+)\\.release\\.json");

    /** A problem the user reads as it is. */
    static final class Problem extends IOException {
        Problem(String message) { super(message); }
    }

    /** One applet found: its id, where it was ("published", "my-applet/published", "" for the top) and its files. */
    static final class Found {
        final String id, place;
        final File bundle;
        /** Null when the build has no release record next to it. */
        final File release;

        Found(String id, String place, File bundle, File release) {
            this.id = id; this.place = place; this.bundle = bundle; this.release = release;
        }

        /** "hn-bookmarks" or "hn-bookmarks in my-applet/published". */
        String label() { return place.isEmpty() ? id : id + " in " + place; }
    }

    /** What a scan copied out: the applets, and the scratch folder to delete once done. */
    static final class Scan {
        final File scratch;
        final List<Found> applets = new ArrayList<>();
        boolean source;

        Scan(File scratch) { this.scratch = scratch; }

        void delete() { deleteTree(scratch); }
    }

    // -----------------------------------------------------------------------------------------
    // Zip

    /** Reads a zip, copying out the bundles and release records it holds. Throws {@link Problem} for the user. */
    static Scan zip(InputStream raw, File scratchParent) throws IOException {
        Scan scan = new Scan(scratch(scratchParent));
        Map<String, File> files = new LinkedHashMap<>();
        Counting counted = new Counting(raw);
        long unpacked = 0;
        int entries = 0;
        try (ZipInputStream zip = new ZipInputStream(counted)) {
            byte[] buffer = new byte[65536];
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (++entries > MAX_ENTRIES) throw new Problem("This zip has too many files. Moksha opens zips with up to " + MAX_ENTRIES + ".");
                String name = entry.getName().replace('\\', '/');
                String[] parts = name.split("/");
                boolean usable = !entry.isDirectory() && safe(name, parts) && parts.length - 1 <= MAX_DEPTH;
                String place = usable ? place(parts) : null;
                String file = parts[parts.length - 1];
                if (usable && place != null && file.equals("applet.json") && !place.endsWith("published")) scan.source = true;
                boolean wanted = usable && place != null && (BUNDLE.matcher(file).matches() || RELEASE.matcher(file).matches());
                File target = wanted ? new File(scan.scratch, UUID.randomUUID().toString()) : null;
                try (OutputStream output = target == null ? null : new FileOutputStream(target)) {
                    for (int count; (count = zip.read(buffer)) != -1; ) {
                        unpacked += count;
                        if (unpacked > MAX_UNCOMPRESSED) throw new Problem("This zip is too large. Moksha opens zips up to 50 MB unpacked.");
                        if (unpacked > RATIO_FLOOR && unpacked > (long) MAX_RATIO * Math.max(1, counted.count)) {
                            throw new Problem("This zip is packed too tightly to open safely.");
                        }
                        if (output != null) output.write(buffer, 0, count);
                    }
                }
                if (target != null) files.put(place.isEmpty() ? file : place + "/" + file, target);
            }
        } catch (Problem problem) {
            scan.delete();
            throw problem;
        } catch (ZipException | IllegalArgumentException error) {
            // Corrupt, password-protected (encrypted entries) or not a zip at all.
            scan.delete();
            throw new Problem("Moksha can't open this zip. It may be damaged or protected with a password.");
        } catch (IOException error) {
            scan.delete();
            throw error;
        }
        if (entries == 0) {
            scan.delete();
            throw new Problem("Moksha can't open this zip. It may be damaged or protected with a password.");
        }
        pair(scan, files);
        return scan;
    }

    /** No `..`, no absolute path, no `__MACOSX`, no dotfile or dot folder, no nested zip. */
    private static boolean safe(String name, String[] parts) {
        if (name.startsWith("/") || name.contains("\0")) return false;
        for (String part : parts) {
            if (part.isEmpty() || part.equals("..") || part.startsWith(".") || part.equals("__MACOSX")) return false;
        }
        return !name.toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    /**
     * The folder a file at {@code parts} sits in when it is one of the places a build can be:
     * "" (top), "published", "x" or "x/published". Null for anywhere else.
     */
    private static String place(String[] parts) {
        if (parts.length == 1) return "";
        if (parts.length == 2) return parts[0];
        if (parts.length == 3 && parts[1].equals("published")) return parts[0] + "/published";
        return null;
    }

    // -----------------------------------------------------------------------------------------
    // Folder

    /** Lists a picked folder (a document tree), copying out the bundles and release records. */
    static Scan folder(ContentResolver resolver, Uri tree, File scratchParent, long maxBundleBytes) throws IOException {
        Scan scan = new Scan(scratch(scratchParent));
        Map<String, File> files = new LinkedHashMap<>();
        long[] copied = {0};
        int[] listed = {0};
        try {
            String root = DocumentsContract.getTreeDocumentId(tree);
            for (Child child : children(resolver, tree, root, listed)) {
                if (child.directory) {
                    collect(resolver, tree, child.id, child.name, scan, files, copied, listed, maxBundleBytes, true);
                } else {
                    take(resolver, tree, child, "", scan, files, copied, maxBundleBytes);
                }
            }
        } catch (IOException | RuntimeException error) {
            scan.delete();
            if (error instanceof Problem) throw (Problem) error;
            if (error instanceof SecurityException) throw new Problem("Moksha can't read this folder. Choose it again.");
            throw error instanceof IOException ? (IOException) error : new IOException(error.getMessage(), error);
        }
        pair(scan, files);
        return scan;
    }

    /** Takes the build files in one folder ("published", "x" or "x/published") and, one level down, its published folder. */
    private static void collect(ContentResolver resolver, Uri tree, String id, String place, Scan scan, Map<String, File> files,
            long[] copied, int[] listed, long maxBundleBytes, boolean descend) throws IOException {
        for (Child child : children(resolver, tree, id, listed)) {
            if (child.directory) {
                if (descend && child.name.equals("published") && !place.equals("published")) {
                    collect(resolver, tree, child.id, place + "/published", scan, files, copied, listed, maxBundleBytes, false);
                }
            } else {
                take(resolver, tree, child, place, scan, files, copied, maxBundleBytes);
            }
        }
    }

    private static void take(ContentResolver resolver, Uri tree, Child child, String place, Scan scan, Map<String, File> files,
            long[] copied, long maxBundleBytes) throws IOException {
        if (child.name.equals("applet.json") && !place.endsWith("published")) scan.source = true;
        if (!BUNDLE.matcher(child.name).matches() && !RELEASE.matcher(child.name).matches()) return;
        File target = new File(scan.scratch, UUID.randomUUID().toString());
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, child.id);
        try (InputStream input = resolver.openInputStream(uri); OutputStream output = new FileOutputStream(target)) {
            if (input == null) throw new IOException("Cannot open " + child.name);
            byte[] buffer = new byte[65536];
            long size = 0;
            for (int count; (count = input.read(buffer)) != -1; ) {
                size += count;
                copied[0] += count;
                if (size > maxBundleBytes || copied[0] > MAX_UNCOMPRESSED) {
                    throw new Problem("The applet files in this folder are too large. Moksha opens up to 50 MB.");
                }
                output.write(buffer, 0, count);
            }
        }
        files.put(place.isEmpty() ? child.name : place + "/" + child.name, target);
    }

    private static final class Child {
        final String id, name;
        final boolean directory;

        Child(String id, String name, boolean directory) { this.id = id; this.name = name; this.directory = directory; }
    }

    /** A folder's children, without dotfiles, `__MACOSX` and zips. Counts toward {@link #MAX_ENTRIES}. */
    private static List<Child> children(ContentResolver resolver, Uri tree, String parent, int[] listed) throws IOException {
        List<Child> result = new ArrayList<>();
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE};
        try (Cursor cursor = resolver.query(uri, columns, null, null, null)) {
            if (cursor == null) throw new Problem("Moksha can't read this folder. Choose it again.");
            while (cursor.moveToNext()) {
                if (++listed[0] > MAX_ENTRIES) throw new Problem("This folder has too many files. Choose the applet's folder or its published folder.");
                String id = cursor.getString(0), name = cursor.getString(1), mime = cursor.getString(2);
                if (id == null || name == null || name.startsWith(".") || name.equals("__MACOSX")) continue;
                if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                result.add(new Child(id, name, DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)));
            }
        }
        return result;
    }

    // -----------------------------------------------------------------------------------------
    // Pairing

    /**
     * Pairs each bundle with the release record of the same id in its folder. An id found in more
     * than one place keeps the first by preference: published, the top, then one folder down.
     */
    private static void pair(Scan scan, Map<String, File> files) {
        Map<String, Found> byId = new LinkedHashMap<>();
        for (Map.Entry<String, File> entry : files.entrySet()) {
            String path = entry.getKey();
            int slash = path.lastIndexOf('/');
            String place = slash < 0 ? "" : path.substring(0, slash), name = path.substring(slash + 1);
            Matcher bundle = BUNDLE.matcher(name);
            if (!bundle.matches()) continue;
            String id = bundle.group(1);
            File release = files.get((place.isEmpty() ? "" : place + "/") + "applet-" + id + ".release.json");
            Found found = new Found(id, place, entry.getValue(), release);
            Found before = byId.get(id);
            if (before == null || rank(place) < rank(before.place)) byId.put(id, found);
        }
        scan.applets.addAll(byId.values());
    }

    private static int rank(String place) {
        if (place.equals("published")) return 0;
        if (place.isEmpty()) return 1;
        if (place.endsWith("/published")) return 2;
        return 3;
    }

    // -----------------------------------------------------------------------------------------
    // Files

    private static File scratch(File parent) throws IOException {
        File folder = new File(parent, "applet-scan-" + UUID.randomUUID());
        if (!folder.mkdirs()) throw new IOException("Cannot create " + folder);
        return folder;
    }

    static void deleteTree(File file) {
        if (file == null) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (!file.delete() && file.exists()) file.deleteOnExit();
    }

    /** Counts the compressed bytes read, for the compression ratio. */
    private static final class Counting extends FilterInputStream {
        long count;

        Counting(InputStream input) { super(input); }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0) count++;
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) count += read;
            return read;
        }

        @Override public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            if (skipped > 0) count += skipped;
            return skipped;
        }
    }
}
