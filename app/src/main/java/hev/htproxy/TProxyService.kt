package hev.htproxy

// Registered by JNI_OnLoad in hev-socks5-tunnel 2.21.0.
object TProxyService {
    init { System.loadLibrary("hev-socks5-tunnel") }
    external fun TProxyStartService(config: String, fd: Int): Boolean
    external fun TProxyStopService(): Boolean
    external fun TProxyIsRunning(): Boolean
    external fun TProxyGetStats(): LongArray
}
