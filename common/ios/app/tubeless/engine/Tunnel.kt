package app.tubeless.engine

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.Foundation.NSLock
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.NI_NUMERICHOST
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.SOCK_DGRAM
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.SO_NOSIGPIPE
import platform.posix.accept
import platform.posix.addrinfo
import platform.posix.bind
import platform.posix.close
import platform.posix.connect
import platform.posix.fcntl
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getnameinfo
import platform.posix.getsockname
import platform.posix.getsockopt
import platform.posix.listen
import platform.posix.memset
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar

/**
 * A way out over IPv4 (Road). URLSession picks the address itself, IPv6 where there is one, and can't be told
 * otherwise; but it can be given a proxy. This is one, on 127.0.0.1: it connects where URLSession asks, over IPv4,
 * and passes the bytes on as they are (encrypted, end to end). It lets only YouTube's own servers through.
 */
@OptIn(ExperimentalForeignApi::class)
internal object Tunnel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = NSLock()
    private var listening = -1
    private var port = 0

    /** its port, 0 when it can't be opened */
    fun port(): Int {
        lock.lock()
        try {
            if (listening >= 0) return port
            memScoped {
                val fd = socket(AF_INET, SOCK_STREAM, 0)
                if (fd < 0) return 0
                val addr = alloc<sockaddr_in>()
                memset(addr.ptr, 0, sizeOf<sockaddr_in>().convert())
                addr.sin_len = sizeOf<sockaddr_in>().convert()
                addr.sin_family = AF_INET.convert()
                addr.sin_addr.s_addr = 0x0100007Fu                 // 127.0.0.1, in network order
                if (bind(fd, addr.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0 || listen(fd, 32) != 0) { close(fd); return 0 }
                val len = alloc<socklen_tVar>(); len.value = sizeOf<sockaddr_in>().convert()
                getsockname(fd, addr.ptr.reinterpret(), len.ptr)
                val p = addr.sin_port.toInt()
                port = ((p and 0xff) shl 8) or ((p shr 8) and 0xff)
                listening = fd
                scope.launch { accepting(fd) }
            }
            return port
        } finally { lock.unlock() }
    }

    private fun accepting(fd: Int) {
        while (true) {
            val c = accept(fd, null, null)
            if (c < 0) {
                // the system closed it (the app was away): the next one to ask opens a new one
                lock.lock(); if (listening == fd) listening = -1; lock.unlock()
                close(fd)
                return
            }
            quiet(c)
            scope.launch { try { serve(c) } catch (_: Throwable) {} finally { close(c) } }
        }
    }

    /** an end that hangs up doesn't end the app */
    private fun quiet(fd: Int) = memScoped {
        val one = alloc<IntVar>(); one.value = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, one.ptr, sizeOf<IntVar>().convert())
    }

    private fun serve(c: Int) {
        // "CONNECT host:443 HTTP/1.1" and its headers; nothing follows them before the answer
        val head = StringBuilder()
        val buf = ByteArray(64 * 1024)
        while (!head.endsWith("\r\n\r\n")) {
            val n = buf.usePinned { recv(c, it.addressOf(0), 4096.convert(), 0) }.toInt()
            if (n <= 0 || head.length > 16384) return
            head.append(buf.decodeToString(0, n))
        }
        val (method, to) = head.lineSequence().first().split(' ').let { it[0] to (it.getOrNull(1) ?: "") }
        val host = to.substringBeforeLast(':')
        val ours = host.endsWith(".googlevideo.com") || host.endsWith(".youtube.com")
        val up = if (method == "CONNECT" && ours && to.endsWith(":443")) open(host) else -1
        if (up < 0) { write(c, "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".encodeToByteArray()); return }
        try {
            if (write(c, "HTTP/1.1 200 OK\r\n\r\n".encodeToByteArray())) pass(c, up, buf)
        } finally { close(up) }
    }

    /** the bytes of both ends to the other, until one is done */
    private fun pass(a: Int, b: Int, buf: ByteArray) = memScoped {
        val ends = allocArray<pollfd>(2)
        ends[0].fd = a; ends[1].fd = b
        while (true) {
            for (i in 0..1) { ends[i].events = POLLIN.convert(); ends[i].revents = 0 }
            if (poll(ends, 2u, 10 * 60_000) <= 0) return@memScoped
            for (i in 0..1) if (ends[i].revents.toInt() != 0) {
                val n = buf.usePinned { recv(ends[i].fd, it.addressOf(0), buf.size.convert(), 0) }.toInt()
                if (n <= 0 || !write(ends[1 - i].fd, buf, n)) return@memScoped
            }
        }
    }

    private fun write(fd: Int, b: ByteArray, size: Int = b.size): Boolean {
        var off = 0
        while (off < size) {
            val n = b.usePinned { send(fd, it.addressOf(off), (size - off).convert(), 0) }.toInt()
            if (n <= 0) return false
            off += n
        }
        return true
    }

    /** a connection to [host] over IPv4; over what there is when IPv4 leads nowhere */
    private fun open(host: String): Int {
        // given as numbers, the system turns them into IPv6 ones where the network has only that (NAT64, many phone networks)
        for (ip in numbers(host).take(2)) { val fd = dial(ip, AF_UNSPEC); if (fd >= 0) return fd }
        return dial(host, AF_UNSPEC)
    }

    private fun numbers(host: String): List<String> {
        val out = ArrayList<String>()
        resolve(host, AF_INET) { a ->
            memScoped {
                val s = allocArray<kotlinx.cinterop.ByteVar>(64)
                if (getnameinfo(a.pointed.ai_addr, a.pointed.ai_addrlen, s, 64u, null, 0u, NI_NUMERICHOST) == 0) out += s.toKString()
            }
            false
        }
        return out
    }

    private fun dial(host: String, family: Int): Int {
        var fd = -1
        resolve(host, family) { a ->
            fd = dial(a)
            fd >= 0
        }
        return fd
    }

    /** connects within 5 seconds, or -1 */
    private fun dial(a: CPointer<addrinfo>): Int = memScoped {
        val fd = socket(a.pointed.ai_family, SOCK_STREAM, 0)
        if (fd < 0) return@memScoped -1
        quiet(fd)
        val flags = fcntl(fd, F_GETFL, 0)
        fcntl(fd, F_SETFL, flags or O_NONBLOCK)
        if (connect(fd, a.pointed.ai_addr, a.pointed.ai_addrlen) != 0) {
            val p = alloc<pollfd>(); p.fd = fd; p.events = POLLOUT.convert(); p.revents = 0
            val err = alloc<IntVar>(); err.value = -1
            val len = alloc<socklen_tVar>(); len.value = sizeOf<IntVar>().convert()
            if (poll(p.ptr, 1u, 5000) != 1 || getsockopt(fd, SOL_SOCKET, SO_ERROR, err.ptr, len.ptr) != 0 || err.value != 0) { close(fd); return@memScoped -1 }
        }
        fcntl(fd, F_SETFL, flags)
        fd
    }

    /** each address of [host] to [use], until it says true */
    private fun resolve(host: String, family: Int, type: Int = SOCK_STREAM, use: (CPointer<addrinfo>) -> Boolean) = memScoped {
        val hints = alloc<addrinfo>()
        memset(hints.ptr, 0, sizeOf<addrinfo>().convert())
        hints.ai_family = family
        hints.ai_socktype = type
        val res = allocPointerTo<addrinfo>()
        if (getaddrinfo(host, "443", hints.ptr, res.ptr) != 0) return@memScoped
        var a = res.value
        while (a != null) { if (use(a)) break; a = a.pointed.ai_next }
        freeaddrinfo(res.value)
    }

    /** whether this device reaches YouTube over IPv6 (connecting UDP sends nothing, it only looks up the route) */
    fun ipv6(): Boolean {
        var yes = false
        resolve("www.youtube.com", AF_INET6, SOCK_DGRAM) { a ->
            val fd = socket(AF_INET6, SOCK_DGRAM, 0)
            if (fd >= 0) { yes = connect(fd, a.pointed.ai_addr, a.pointed.ai_addrlen) == 0; close(fd) }
            true
        }
        return yes
    }
}
