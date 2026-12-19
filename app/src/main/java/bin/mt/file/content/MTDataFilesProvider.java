package bin.mt.file.content;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.system.ErrnoException;
import android.system.Os;
import android.system.StructStat;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

public class MTDataFilesProvider extends DocumentsProvider {
    public static final String COLUMN_MT_EXTRAS = "mt_extras";
    public static final String COLUMN_MT_PATH = "mt_path";
    public static final String METHOD_SET_LAST_MODIFIED = "mt:setLastModified";
    public static final String METHOD_SET_PERMISSIONS = "mt:setPermissions";
    public static final String METHOD_CREATE_SYMLINK = "mt:createSymlink";

    private static final String[] DEFAULT_ROOT_PROJECTION = new String[]{
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_MIME_TYPES,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID
    };

    private static final String[] DEFAULT_DOCUMENT_PROJECTION = new String[]{
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE,
            COLUMN_MT_EXTRAS,
    };

    private String packageName;
    private volatile boolean pathsInitialized = false;
    private File dataDir;
    private File userDeDataDir;
    private File androidDataDir;
    private File androidObbDir;

    /**
     * @noinspection ALL
     */
    @Override
    public void attachInfo(Context context, ProviderInfo info) {
        super.attachInfo(context, info);
        // 仅记录包名，外部存储目录（getExternalFilesDir / getObbDir 会触发 StorageManagerService IPC
        // 与 FUSE stat）延迟到真正被外部文件管理器查询时再初始化，避免拖慢冷启动首帧。
        try {
            packageName = context.getPackageName();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private String ensurePackageName() {
        if (packageName == null) {
            Context context = getContext();
            if (context != null) {
                packageName = context.getPackageName();
            }
        }
        return packageName;
    }

    private void ensurePathsInitialized() {
        if (pathsInitialized && dataDir != null) {
            return;
        }
        synchronized (this) {
            if (pathsInitialized && dataDir != null) {
                return;
            }
            Context context = getContext();
            if (context == null) {
                return;
            }
            if (packageName == null) {
                packageName = context.getPackageName();
            }
            try {
                File filesDir = context.getFilesDir();
                if (filesDir != null) {
                    dataDir = filesDir.getParentFile();
                    if (dataDir != null) {
                        String dataDirPath = dataDir.getPath();
                        if (dataDirPath.startsWith("/data/user/")) {
                            userDeDataDir = new File("/data/user_de/" + dataDirPath.substring(11));
                        }
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            try {
                File externalFilesDir = context.getExternalFilesDir(null);
                if (externalFilesDir != null) {
                    androidDataDir = externalFilesDir.getParentFile();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            try {
                androidObbDir = context.getObbDir();
            } catch (Exception e) {
                e.printStackTrace();
            }
            // 仅在核心 dataDir 解析成功后标记已初始化，避免异常时永久锁死为 null
            if (dataDir != null) {
                pathsInitialized = true;
            }
        }
    }

    /**
     * 若早期查询时外置存储尚未挂载就绪导致 androidDataDir / androidObbDir 仍为 null，
     * 在列出根目录子项时轻量补查缺失项，避免整个进程生命周期内都看不到 android_data / android_obb。
     */
    private void retryExternalDirsIfMissing() {
        if (androidDataDir != null && androidObbDir != null) {
            return;
        }
        synchronized (this) {
            Context context = getContext();
            if (context == null) {
                return;
            }
            if (androidDataDir == null) {
                try {
                    File externalFilesDir = context.getExternalFilesDir(null);
                    if (externalFilesDir != null) {
                        androidDataDir = externalFilesDir.getParentFile();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            if (androidObbDir == null) {
                try {
                    androidObbDir = context.getObbDir();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    /**
     * 返回null表示在根目录
     */
    private File getFileForDocId(String docId) throws FileNotFoundException {
        return getFileForDocId(docId, true);
    }

    /**
     * 返回null表示在根目录
     */
    private File getFileForDocId(String docId, boolean checkExists) throws FileNotFoundException {
        ensurePathsInitialized();
        String pkg = ensurePackageName();
        String filename = docId;
        if (pkg != null && filename != null && filename.startsWith(pkg)) {
            filename = filename.substring(pkg.length());
        } else {
            throw new FileNotFoundException(docId + " not found");
        }
        if (filename.startsWith("/")) {
            filename = filename.substring(1);
        }
        if (filename.isEmpty()) {
            return null;
        }
        String type;
        String subPath;
        int i = filename.indexOf('/');
        if (i == -1) {
            type = filename;
            subPath = "";
        } else {
            type = filename.substring(0, i);
            subPath = filename.substring(i + 1);
        }
        File f = null;
        if (type.equalsIgnoreCase("data") && dataDir != null) {
            f = new File(dataDir, subPath);
        } else if (type.equalsIgnoreCase("android_data") && androidDataDir != null) {
            f = new File(androidDataDir, subPath);
        } else if (type.equalsIgnoreCase("android_obb") && androidObbDir != null) {
            f = new File(androidObbDir, subPath);
        } else if (type.equalsIgnoreCase("user_de_data") && userDeDataDir != null) {
            f = new File(userDeDataDir, subPath);
        }
        if (f == null) {
            throw new FileNotFoundException(docId + " not found");
        }
        if (checkExists) {
            try {
                Os.lstat(f.getPath()); // 不能用File.exists: 如果file是个link，且目标无法访问，则exists返回false
            } catch (Exception e) {
                throw new FileNotFoundException(docId + " not found");
            }
        }
        return f;
    }

    @Override
    public Cursor queryRoots(String[] projection) {
        final MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_ROOT_PROJECTION);
        final Context context = getContext();
        if (context == null) {
            return result;
        }
        final String pkg = ensurePackageName();
        final ApplicationInfo applicationInfo = context.getApplicationInfo();
        final String applicationName = applicationInfo.loadLabel(context.getPackageManager()).toString();
        final MatrixCursor.RowBuilder row = result.newRow();
        row.add(Root.COLUMN_ROOT_ID, pkg);
        row.add(Root.COLUMN_DOCUMENT_ID, pkg);
        row.add(Root.COLUMN_SUMMARY, pkg);
        row.add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE | Root.FLAG_SUPPORTS_IS_CHILD);
        row.add(Root.COLUMN_TITLE, applicationName);
        row.add(Root.COLUMN_MIME_TYPES, "*/*");
        row.add(Root.COLUMN_ICON, applicationInfo.icon);
        return result;
    }

    @Override
    public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        final MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        includeFile(result, documentId, null);
        return result;
    }

    @Override
    public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder) throws FileNotFoundException {
        if (parentDocumentId.endsWith("/")) {
            parentDocumentId = parentDocumentId.substring(0, parentDocumentId.length() - 1);
        }
        final MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        final boolean alreadyInitialized = pathsInitialized;
        final File parent = getFileForDocId(parentDocumentId);
        if (parent == null) {
            if (alreadyInitialized) {
                retryExternalDirsIfMissing();
            }
            if (dataDir != null) {
                includeFile(result, parentDocumentId + "/data", dataDir);
            }
            if (androidDataDir != null && androidDataDir.exists()) {
                includeFile(result, parentDocumentId + "/android_data", androidDataDir);
            }
            if (androidObbDir != null && androidObbDir.exists()) {
                includeFile(result, parentDocumentId + "/android_obb", androidObbDir);
            }
            if (userDeDataDir != null && userDeDataDir.exists()) {
                includeFile(result, parentDocumentId + "/user_de_data", userDeDataDir);
            }
        } else {
            File[] files = parent.listFiles();
            if (files != null) {
                for (File file : files) {
                    includeFile(result, parentDocumentId + "/" + file.getName(), file);
                }
            }
        }
        return result;
    }

    @Override
    public ParcelFileDescriptor openDocument(final String documentId, String mode, CancellationSignal signal) throws FileNotFoundException {
        final File file = getFileForDocId(documentId, false);
        if (file == null) {
            throw new FileNotFoundException(documentId + " not found");
        }
        final int fileMode = parseFileMode(mode);
        return ParcelFileDescriptor.open(file, fileMode);
    }

    private static int parseFileMode(String mode) {
        switch (mode) {
            case "r":
                return ParcelFileDescriptor.MODE_READ_ONLY;
            case "w":
            case "wt":
                return ParcelFileDescriptor.MODE_WRITE_ONLY
                        | ParcelFileDescriptor.MODE_CREATE
                        | ParcelFileDescriptor.MODE_TRUNCATE;
            case "wa":
                return ParcelFileDescriptor.MODE_WRITE_ONLY
                        | ParcelFileDescriptor.MODE_CREATE
                        | ParcelFileDescriptor.MODE_APPEND;
            case "rw":
                return ParcelFileDescriptor.MODE_READ_WRITE
                        | ParcelFileDescriptor.MODE_CREATE;
            case "rwt":
                return ParcelFileDescriptor.MODE_READ_WRITE
                        | ParcelFileDescriptor.MODE_CREATE
                        | ParcelFileDescriptor.MODE_TRUNCATE;
            default:
                throw new IllegalArgumentException("Invalid mode: " + mode);
        }
    }

    @Override
    public boolean onCreate() {
        try {
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public String createDocument(String parentDocumentId, String mimeType, String displayName) throws FileNotFoundException {
        File parent = getFileForDocId(parentDocumentId);
        if (parent != null) {
            File newFile = new File(parent, displayName);
            int noConflictId = 2;
            while (newFile.exists()) {
                newFile = new File(parent, displayName + " (" + noConflictId++ + ")");
            }
            try {
                boolean succeeded;
                if (Document.MIME_TYPE_DIR.equals(mimeType)) {
                    succeeded = newFile.mkdir();
                } else {
                    succeeded = newFile.createNewFile();
                }
                if (succeeded) {
                    return parentDocumentId.endsWith("/") ? parentDocumentId + newFile.getName() : parentDocumentId + "/" + newFile.getName();
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        throw new FileNotFoundException("Failed to create document in " + parentDocumentId + " with name " + displayName);
    }

    @Override
    public void deleteDocument(String documentId) throws FileNotFoundException {
        File file = getFileForDocId(documentId);
        if (file == null || !deleteFile(file)) {
            throw new FileNotFoundException("Failed to delete document " + documentId);
        }
    }

    private static boolean deleteFile(File file) {
        if (file.isDirectory() && !isSymbolicLink(file)) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteFile(child)) {
                        return false;
                    }
                }
            }
        }
        return file.delete();
    }

    private static boolean isSymbolicLink(File file) {
        try {
            StructStat stat = Os.lstat(file.getPath());
            //noinspection OctalInteger
            return (stat.st_mode & 0170000) == 0120000;
        } catch (ErrnoException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public void removeDocument(String documentId, String parentDocumentId) throws FileNotFoundException {
        deleteDocument(documentId);
    }

    @Override
    public String renameDocument(String documentId, String displayName) throws FileNotFoundException {
        File file = getFileForDocId(documentId);
        if (file != null) {
            File target = new File(file.getParentFile(), displayName);
            if (file.renameTo(target)) {
                int i = documentId.lastIndexOf('/', documentId.length() - 2);
                return documentId.substring(0, i) + "/" + displayName;
            }
        }
        throw new FileNotFoundException("Failed to rename document " + documentId + " to " + displayName);
    }

    @Override
    public String moveDocument(String sourceDocumentId, String sourceParentDocumentId, String targetParentDocumentId) throws FileNotFoundException {
        File sourceFile = getFileForDocId(sourceDocumentId);
        File targetDir = getFileForDocId(targetParentDocumentId);
        if (sourceFile != null && targetDir != null) {
            File targetFile = new File(targetDir, sourceFile.getName());
            if (!targetFile.exists() && sourceFile.renameTo(targetFile)) {
                return targetParentDocumentId.endsWith("/") ? targetParentDocumentId + targetFile.getName() : targetParentDocumentId + "/" + targetFile.getName();
            }
        }
        throw new FileNotFoundException("Filed to move document " + sourceDocumentId + " to " + targetParentDocumentId);
    }

    @Override
    public String getDocumentType(String documentId) throws FileNotFoundException {
        File file = getFileForDocId(documentId);
        return file == null ? Document.MIME_TYPE_DIR : getMimeType(file);
    }

    @Override
    public boolean isChildDocument(String parentDocumentId, String documentId) {
        return documentId.startsWith(parentDocumentId);
    }

    private static String getMimeType(File file) {
        if (file.isDirectory()) {
            return Document.MIME_TYPE_DIR;
        } else {
            final String name = file.getName();
            final int lastDot = name.lastIndexOf('.');
            if (lastDot >= 0) {
                final String extension = name.substring(lastDot + 1).toLowerCase();
                final String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                if (mime != null) return mime;
            }
            return "application/octet-stream";
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle result = super.call(method, arg, extras);
        if (result != null) {
            return result;
        }
        if (!method.startsWith("mt:")) {
            return null;
        }
        Bundle out = new Bundle();
        try {
            Uri uri = extras.getParcelable("uri");
            List<String> pathSegments = uri.getPathSegments();
            String documentId = pathSegments.size() >= 4 ? pathSegments.get(3) : pathSegments.get(1);
            switch (method) {
                case METHOD_SET_LAST_MODIFIED: {
                    File file = getFileForDocId(documentId);
                    if (file == null) {
                        out.putBoolean("result", false);
                    } else {
                        long time = extras.getLong("time");
                        out.putBoolean("result", file.setLastModified(time));
                    }
                    break;
                }
                case METHOD_SET_PERMISSIONS: {
                    File file = getFileForDocId(documentId);
                    if (file == null) {
                        out.putBoolean("result", false);
                    } else {
                        int permissions = extras.getInt("permissions");
                        try {
                            Os.chmod(file.getPath(), permissions);
                            out.putBoolean("result", true);
                        } catch (ErrnoException e) {
                            out.putBoolean("result", false);
                            out.putString("message", e.getMessage());
                        }
                    }
                    break;
                }
                case METHOD_CREATE_SYMLINK: {
                    File file = getFileForDocId(documentId, false);
                    if (file == null) {
                        out.putBoolean("result", false);
                    } else {
                        String path = extras.getString("path");
                        try {
                            Os.symlink(path, file.getPath());
                            out.putBoolean("result", true);
                        } catch (ErrnoException e) {
                            out.putBoolean("result", false);
                            out.putString("message", e.getMessage());
                        }
                    }
                    break;
                }
                default:
                    out.putBoolean("result", false);
                    out.putString("message", "Unsupported method: " + method);
                    break;
            }
        } catch (Exception e) {
            out.putBoolean("result", false);
            out.putString("message", e.toString());
        }
        return out;
    }

    /**
     * Add a representation of a file to a cursor.
     *
     * @param result the cursor to modify
     * @param docId  the document ID representing the desired file (may be null if given file)
     */
    @SuppressWarnings("OctalInteger")
    private void includeFile(MatrixCursor result, String docId, File file)
            throws FileNotFoundException {
        ensurePathsInitialized();
        if (file == null) {
            file = getFileForDocId(docId);
        }
        if (file == null) {
            final MatrixCursor.RowBuilder row = result.newRow();
            row.add(Document.COLUMN_DOCUMENT_ID, packageName);
            row.add(Document.COLUMN_DISPLAY_NAME, packageName);
            row.add(Document.COLUMN_SIZE, 0L);
            row.add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR);
            row.add(Document.COLUMN_LAST_MODIFIED, 0);
            row.add(Document.COLUMN_FLAGS, 0);
            return;
        }

        int flags = 0;
        if (file.isDirectory()) {
            if (file.canWrite()) {
                flags |= Document.FLAG_DIR_SUPPORTS_CREATE;
            }
        } else if (file.canWrite()) {
            flags |= Document.FLAG_SUPPORTS_WRITE;
        }
        File parentFile = file.getParentFile();
        if (parentFile != null && parentFile.canWrite()) {
            flags |= Document.FLAG_SUPPORTS_DELETE;
            flags |= Document.FLAG_SUPPORTS_RENAME;
        }
        String path = file.getPath();
        final String displayName;
        boolean addExtras = false;
        if (dataDir != null && path.equals(dataDir.getPath())) {
            displayName = "data";
        } else if (androidDataDir != null && path.equals(androidDataDir.getPath())) {
            displayName = "android_data";
        } else if (androidObbDir != null && path.equals(androidObbDir.getPath())) {
            displayName = "android_obb";
        } else if (userDeDataDir != null && path.equals(userDeDataDir.getPath())) {
            displayName = "user_de_data";
        } else {
            displayName = file.getName();
            addExtras = true;
        }
        final MatrixCursor.RowBuilder row = result.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, docId);
        row.add(Document.COLUMN_DISPLAY_NAME, displayName);
        row.add(Document.COLUMN_SIZE, file.length());
        row.add(Document.COLUMN_MIME_TYPE, getMimeType(file));
        row.add(Document.COLUMN_LAST_MODIFIED, file.lastModified());
        row.add(Document.COLUMN_FLAGS, flags);
        row.add(COLUMN_MT_PATH, file.getAbsolutePath());
        if (addExtras) {
            try {
                StringBuilder sb = new StringBuilder();
                StructStat stat = Os.lstat(path);
                sb.append(stat.st_mode)
                        .append("|").append(stat.st_uid)
                        .append("|").append(stat.st_gid);
                if ((stat.st_mode & 0170000) == 0120000) {
                    sb.append("|").append(Os.readlink(path));
                }
                row.add(COLUMN_MT_EXTRAS, sb.toString());
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

}
