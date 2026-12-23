package app.thor.capture.core;

interface IShell {
    // the code Shizuku sends to end the service
    void destroy() = 16777114;
    String exec(String command) = 1;
    void record(in ParcelFileDescriptor link, String args) = 2;
}
