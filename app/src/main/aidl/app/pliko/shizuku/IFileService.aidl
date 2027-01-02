package app.pliko.shizuku;

// Runs in a process started by Shizuku with shell (or root) rights, so it can reach
// Android/data and Android/obb. Listings are streamed through a pipe to avoid binder limits.
interface IFileService {
    void destroy() = 16777114;
    void exit() = 1;
    ParcelFileDescriptor list(String path) = 2;
    String stat(String path) = 3;
    ParcelFileDescriptor openRead(String path) = 4;
    ParcelFileDescriptor openWrite(String path) = 5;
    boolean mkdirs(String path) = 6;
    boolean createFile(String path) = 7;
    boolean delete(String path) = 8;
    boolean rename(String from, String to) = 9;
    boolean setLastModified(String path, long time) = 10;
    int uid() = 11;
    // Runs a shell script; returns "<exit code>\n<output>".
    String exec(String script) = 12;
    // Starts "pm install" for an APK of this size and returns the pipe to write it to.
    ParcelFileDescriptor openInstall(long size, int userId) = 13;
    // Waits for that installation; returns "<exit code>\n<output>".
    String installResult() = 14;
}
