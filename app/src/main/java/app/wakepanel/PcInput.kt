package app.wakepanel

import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Virtual mouse + keyboard on the PC.
 *
 * Opens one SSH session and runs [HELPER] with the PC's own python3. The helper creates a
 * /dev/uinput device and reads one command per line from stdin, so nothing is installed on the PC.
 *
 *   m dx dy      move          s v h      scroll (wheel notches)
 *   b L|R|M 1|0  button down/up c L|R|M   click
 *   t text       type text     k NAME     key or combo, e.g. ENTER, CTRL+C
 */
class PcInput(private val prefs: Prefs, private val onStatus: (String) -> Unit) {

    private val main = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingQueue<String>()
    @Volatile private var worker: Thread? = null
    @Volatile private var running = false

    fun move(dx: Int, dy: Int) { if (dx != 0 || dy != 0) send("m $dx $dy") }
    fun scroll(notches: Int) { if (notches != 0) send("s $notches 0") }
    fun button(b: String, down: Boolean) = send("b $b ${if (down) 1 else 0}")
    fun click(b: String = "L") = send("c $b")
    fun key(name: String) = send("k $name")

    fun type(text: String) {
        text.split('\n').forEachIndexed { i, part ->
            if (i > 0) send("k ENTER")
            if (part.isNotEmpty()) send("t $part")
        }
    }

    private fun send(line: String) {
        ensureStarted()
        if (queue.size < 500) queue.offer(line)
    }

    @Synchronized
    private fun ensureStarted() {
        if (worker?.isAlive == true) return
        if (prefs.pcIp.isBlank()) { status("Set the PC IP in settings"); return }
        running = true
        worker = Thread({ runSession() }, "pc-input").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
        queue.clear()
    }

    private fun runSession() {
        status("Connecting to PC…")
        var session: Session? = null
        var ch: ChannelExec? = null
        try {
            session = Ssh.openSession(prefs)
            ch = session.openChannel("exec") as ChannelExec
            ch.setCommand(command())
            val stdin = ch.outputStream
            val stdout = ch.inputStream
            val stderr = ch.extInputStream
            ch.connect(5000)
            readLines(stdout)
            readLines(stderr)

            while (running && !ch.isClosed) {
                var line = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                if (line.startsWith("m ")) line = coalesceMoves(line)
                stdin.write((line + "\n").toByteArray())
                stdin.flush()
            }
            if (running && ch.isClosed) status("PC input stopped (exit ${ch.exitStatus})")
        } catch (e: InterruptedException) {
            // stopped
        } catch (e: Exception) {
            if (running) status("PC input failed: ${e.message}")
        } finally {
            try { ch?.outputStream?.write("q\n".toByteArray()); ch?.outputStream?.flush() } catch (_: Exception) {}
            ch?.disconnect()
            session?.disconnect()
            synchronized(this) { if (worker === Thread.currentThread()) worker = null }
        }
    }

    /** Merge queued pointer moves into one so a slow link never lags behind the finger. */
    private fun coalesceMoves(first: String): String {
        var (dx, dy) = first.substring(2).split(' ').map { it.toInt() }
        while (queue.peek()?.startsWith("m ") == true) {
            val p = queue.poll()?.substring(2)?.split(' ') ?: break
            dx += p[0].toInt()
            dy += p[1].toInt()
        }
        return "m $dx $dy"
    }

    private fun readLines(stream: InputStream) {
        Thread({
            try {
                BufferedReader(InputStreamReader(stream)).forEachLine { line ->
                    when {
                        line.startsWith("READY") -> status("PC input ready")
                        line.contains("Permission denied") ->
                            status("No access to /dev/uinput on the PC (see README › Touchpad)")
                        line.contains("No such file") && line.contains("uinput") ->
                            status("The PC has no /dev/uinput (run: sudo modprobe uinput)")
                        line.contains("python3: not found") || line.contains("command not found") ->
                            status("python3 not found on the PC")
                        line.startsWith("ERR") -> status("PC input: ${line.removePrefix("ERR").trim()}")
                    }
                }
            } catch (_: Exception) {
            }
        }, "pc-input-reader").apply { isDaemon = true; start() }
    }

    private fun status(s: String) = main.post { onStatus(s) }

    private fun command(): String {
        val b64 = Base64.encodeToString(HELPER.toByteArray(), Base64.NO_WRAP)
        return "python3 -u -c \"import base64;exec(base64.b64decode('$b64'))\""
    }

    companion object {
        /** Runs on the PC (python3 standard library only). */
        private const val HELPER = """
import os, sys, struct, fcntl, time

UI_SET_EVBIT, UI_SET_KEYBIT, UI_SET_RELBIT = 0x40045564, 0x40045565, 0x40045566
UI_DEV_CREATE, UI_DEV_DESTROY = 0x5501, 0x5502
EV_SYN, EV_KEY, EV_REL = 0, 1, 2
REL_X, REL_Y, REL_HWHEEL, REL_WHEEL = 0, 1, 6, 8
SHIFT = 42

K = {'ESC': 1, 'BACKSPACE': 14, 'TAB': 15, 'ENTER': 28, 'CTRL': 29, 'SHIFT': 42, 'ALT': 56,
     'SPACE': 57, 'META': 125, 'SUPER': 125, 'UP': 103, 'DOWN': 108, 'LEFT': 105, 'RIGHT': 106,
     'HOME': 102, 'END': 107, 'PAGEUP': 104, 'PAGEDOWN': 109, 'DELETE': 111,
     'MUTE': 113, 'VOLUMEDOWN': 114, 'VOLUMEUP': 115}
for i, c in enumerate('1234567890'):
    K[c] = 2 + i
for row, start in (('qwertyuiop', 16), ('asdfghjkl', 30), ('zxcvbnm', 44)):
    for i, c in enumerate(row):
        K[c.upper()] = start + i
for i in range(10):
    K['F%d' % (i + 1)] = 59 + i
K['F11'], K['F12'] = 87, 88
K.update({'MINUS': 12, 'EQUAL': 13, 'LEFTBRACE': 26, 'RIGHTBRACE': 27, 'SEMICOLON': 39,
          'APOSTROPHE': 40, 'GRAVE': 41, 'BACKSLASH': 43, 'COMMA': 51, 'DOT': 52, 'SLASH': 53})

CH = {}
for c in 'abcdefghijklmnopqrstuvwxyz':
    CH[c] = (K[c.upper()], 0)
    CH[c.upper()] = (K[c.upper()], 1)
for c in '1234567890':
    CH[c] = (K[c], 0)
for c, d in zip('!@#$%^&*()', '1234567890'):
    CH[c] = (K[d], 1)
for c, k in {'-': 12, '=': 13, '[': 26, ']': 27, ';': 39, "'": 40, '`': 41, '\\': 43,
             ',': 51, '.': 52, '/': 53, ' ': 57, '\t': 15}.items():
    CH[c] = (k, 0)
for c, k in {'_': 12, '+': 13, '{': 26, '}': 27, ':': 39, '"': 40, '~': 41, '|': 43,
             '<': 51, '>': 52, '?': 53}.items():
    CH[c] = (k, 1)
BTN = {'L': 0x110, 'R': 0x111, 'M': 0x112}

fd = os.open('/dev/uinput', os.O_WRONLY | os.O_NONBLOCK)
for ev in (EV_KEY, EV_REL, EV_SYN):
    fcntl.ioctl(fd, UI_SET_EVBIT, ev)
# Register EVERY keycode we may emit (punctuation included), or the kernel drops it.
for code in sorted(set(K.values()) | {k for k, _ in CH.values()} | set(BTN.values())):
    fcntl.ioctl(fd, UI_SET_KEYBIT, code)
for r in (REL_X, REL_Y, REL_HWHEEL, REL_WHEEL):
    fcntl.ioctl(fd, UI_SET_RELBIT, r)
os.write(fd, struct.pack('80sHHHHi', b'WakePanel virtual input', 3, 0x1209, 0x5750, 1, 0) + bytes(64 * 4 * 4))
fcntl.ioctl(fd, UI_DEV_CREATE)
time.sleep(0.3)

def emit(t, c, v):
    os.write(fd, struct.pack('llHHi', 0, 0, t, c, v))

def syn():
    emit(EV_SYN, 0, 0)

def tap(code, mods=()):
    for m in mods:
        emit(EV_KEY, m, 1)
    emit(EV_KEY, code, 1)
    syn()
    emit(EV_KEY, code, 0)
    for m in reversed(mods):
        emit(EV_KEY, m, 0)
    syn()

print('READY', flush=True)
try:
    while True:
        line = sys.stdin.readline()
        if not line:
            break
        line = line.rstrip('\n')
        op, _, arg = line.partition(' ')
        try:
            if op == 'm':
                dx, dy = arg.split()
                emit(EV_REL, REL_X, int(dx))
                emit(EV_REL, REL_Y, int(dy))
                syn()
            elif op == 's':
                parts = (arg.split() + ['0', '0'])[:2]
                if int(parts[0]):
                    emit(EV_REL, REL_WHEEL, int(parts[0]))
                if int(parts[1]):
                    emit(EV_REL, REL_HWHEEL, int(parts[1]))
                syn()
            elif op == 'b':
                name, state = arg.split()
                emit(EV_KEY, BTN[name], int(state))
                syn()
            elif op == 'c':
                code = BTN[arg or 'L']
                emit(EV_KEY, code, 1)
                syn()
                emit(EV_KEY, code, 0)
                syn()
            elif op == 't':
                for ch in arg:
                    if ch in CH:
                        code, shifted = CH[ch]
                        tap(code, (SHIFT,) if shifted else ())
            elif op == 'k':
                codes = [K[p] for p in arg.upper().split('+')]
                tap(codes[-1], codes[:-1])
            elif op == 'q':
                break
        except Exception as e:
            print('ERR', e, flush=True)
finally:
    fcntl.ioctl(fd, UI_DEV_DESTROY)
    os.close(fd)
"""
    }
}
