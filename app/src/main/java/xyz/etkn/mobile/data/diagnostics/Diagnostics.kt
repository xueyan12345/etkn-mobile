package xyz.etkn.mobile.data.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Display
import androidx.annotation.RequiresApi
import xyz.etkn.mobile.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Error-focused local log, exported by day and time range from 我的 → 导出日志.
 *
 * A `logcat -f` child keeps only this UID's errors (`*:E`, which includes crash backtraces) plus
 * the app's own `ETKN*` lines, stamped with the year so a day can be cut out. Files rotate at
 * 256 KB × 8 and anything older than [KEEP_DAYS] is deleted at start-up. Java crashes are also
 * appended synchronously in the same line format. Nothing leaves the device unless exported,
 * and the export strips tokens and URL query strings.
 */
object Diagnostics {
    private const val TAG = "ETKN"
    private const val LOG = "app.log"
    private const val CRASH = "crash.log"
    private const val FILES = 8
    private const val KEEP_DAYS = 7L

    /**
     * 用户口径（2026-11-26）**日志按 PID 抓，不再维护 tag 白名单**。
     *
     * 这个坑犯了两次：
     *  · 2026-11-23 漏了 ETKN-Rotate → 平板旋转的日志一条没进文件
     *  · 2026-11-26 漏了 ETKN-Cache → 缓存相关 5 条日志一条没进文件，
     *    排查「本地缓存不生效」时完全没有证据，只能靠猜
     *
     * 用户原话：「你以后加什么功能啥的，都要把这个功能相关日志放在这个往日志里写的
     * 功能里边，要不以后有啥问题，我导出日志你也看不见」
     *
     * 所以彻底改掉白名单机制：用 `--pid=<本进程>` 抓**本进程产生的所有日志**。
     * 好处：
     *  · 以后任何新模块、新 tag、任何级别（info/warn/error）都自动进文件，不可能再漏
     *  · 不再需要「加日志时记得同步改白名单」这种靠人记的动作
     *  · 本进程的崩溃堆栈、库报错也一并在里面，排查更完整
     * 代价：文件写入量比只抓 ETKN*:I 略大（但原来是 *:E 抓全系统错误，总量并不小），
     * 轮转仍是 256KB × 8，够用。
     */
    /**
     * 用户口径（2026-11-26）**必须用 get() 惰性求值，不能在字段初始化时调 Process.myPid()**。
     *
     * 原因：`object Diagnostics` 的静态初始化在单元测试环境里也会执行，
     * 那里 `Process.myPid()` 的行为和 Android 运行时不同，
     * 直接写在字段初始化表达式里会让整个 object 初始化失败
     * （表现为 `ExceptionInInitializerError` → 所有引用 Diagnostics 的测试全挂）。
     *
     * 改成 getter 之后：只有真正 start() 抓日志时才求值，测试环境不触发。
     */
    private val filter: List<String> get() = listOf("--pid=${Process.myPid()}")

    /**
     * 兜底用的 tag 白名单：仅当 PID 过滤不可用时才用（例如某些定制 ROM 的 logcat
     * 不支持 --pid）。正常情况下走上面的 FILTER。
     *
     * 新增 ETKN 标签时可以往这里补，但**不补也不会漏**（主路径按 PID 抓）。
     */
    private val FALLBACK_FILTER = listOf(
        "ETKN", "ETKN-Cache", "ETKN-Detail", "ETKN-Disc", "ETKN-Mpv",
        "ETKN-Play", "ETKN-Player", "ETKN-Rotate",
    ).map { "$it:I" } + "*:E"

    /**
     * 用户口径（2026-11-26）**日志改成「开关控制 + 每次一个文件」**。
     *
     * 需求背景（用户原话）：
     *  「导出的日志越来越大了……加个开关只有开关打开才会保存日志记录，
     *    这样只有有问题的时候才记录日志，还能保证日志比较小导出也比较方便」
     *
     * 所以：
     *  · 默认【不记录】—— 不打开开关就完全不写盘，一点空间都不占
     *  · 打开开关 → 开始记录，文件按会话命名 `exo_log_26-10-29_08-07-08.log`
     *  · 每个会话一个文件，不再是一直往同一个日志里追加
     *  · 单个会话文件限制 8MB，超了就停（避免又变巨大）
     */
    /**
     * 注意：这里必须是 java.lang.Process（进程对象），
     * 不是 android.os.Process（那个是静态工具类，已单独 import）。
     */
    @Volatile private var recorder: java.lang.Process? = null

    /** 开关状态（内存镜像；持久化在设置里，见 AppSettings.diagnosticsEnabled）。 */
    @Volatile var enabled: Boolean = false
        private set

    /** 当前会话的日志文件（关闭时为空）。 */
    @Volatile private var sessionFile: File? = null

    private val writeLock = Any()
    private val stampFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    /** 兼容 2 参数调用 */
    fun record(tag: String, msg: String) = record('I', tag, msg, null)

    /** 直接写入当前会话日志文件（标准 threadtime,year 格式，不依赖 logcat）。 */
    fun record(level: Char, tag: String, msg: String, tr: Throwable? = null) {
        if (!enabled) return
        val file = sessionFile ?: return
        runCatching {
            val stamp = stampFmt.get()!!.format(Date())
            val pid = Process.myPid()
            val tid = Process.myTid()
            val line = "$stamp $pid $tid $level $tag: $msg\n"
            val stack = if (tr != null) Log.getStackTraceString(tr).trimEnd() + "\n" else ""
            synchronized(writeLock) {
                if (file.length() < 8L * 1024 * 1024) {
                    file.appendText(line + stack)
                }
            }
        }
    }

    /** 本次会话的日志文件路径，供导出页列出。 */
    fun currentFile(): File? = sessionFile?.takeIf { it.isFile }

    /**
     * 打开/关闭日志记录。
     * @return 开关后的实际状态（打开成功为 true）
     */
    fun setEnabled(context: Context, on: Boolean): Boolean {
        if (on == enabled) return enabled
        if (on) {
            /**
             * 用户口径（2026-11-27）**日志采集绝不能把 App 搞崩**。
             *
             * 修的 bug：1.7.5 里加了 `logcat -c` 清缓冲，实测导致闪退
             * （用户反馈「闪退了」，crash.log 里只有时间没有堆栈，
             * 说明是 logcat 子进程相关异常把主流程带崩的）。
             *
             * 现在：整段包在 try/catch 里 —— 采集失败最多是「没有日志」，
             * 绝不影响播放和任何功能。
             */
            enabled = runCatching { startSession(context) }
                .onFailure { Log.w(TAG, "log session crashed, disabled", it) }
                .getOrDefault(false)
            if (!enabled) Log.w(TAG, "log session failed to start")
        } else {
            enabled = false
            stopSession()
        }
        return enabled
    }

    private fun sessionFileName(): String {
        val stamp = SimpleDateFormat("yy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        return "exo_log_$stamp.log"
    }

    /**
     * 用户口径（2026-11-26）**日志必须真的写进文件（上一版开关打开也是空的）**。
     *
     * ── 上一版为什么完全没日志 ──
     * 用的是 `logcat -f <path>`，让 logcat 进程自己创建并写文件。
     * 但这个参数在应用沙盒下**经常静默失败**：
     *  · logcat 以 shell 身份运行，写不了 app 私有目录（/data/user/0/<pkg>/...）
     *  · 进程能起来、也不报错，就是文件不产生内容
     *  · 所以开关打开、播放一段、回去看 —— 一个字都没有
     *
     * ── 现在改成 ──
     * 自己读自己写，完全不依赖 logcat 的落盘能力：
     *  · `logcat` 只负责把日志打到 **stdout**（这个一定能拿到）
     *  · 应用开一个后台线程读 stdout，逐行 append 到自己的文件
     *  · 文件写在 app 私有目录，权限天然没问题
     *  · 单个文件到 8MB 就滚动（exo_log_xxx.log → .1）
     */
    private fun startSession(context: Context): Boolean {
        if (recorder != null) return true
        val dir = directory(context)
        cleanup(dir)
        val file = File(dir, sessionFileName())
        /**
         * 用户口径（2026-11-26）**用「自己读日志缓冲」的方式，最可靠**。
         *
         * 前两版失败的原因（都已实测排除）：
         *  · `logcat -f <path>`：logcat 以 shell 身份跑，写不进 app 私有目录
         *    进程能起来、不报错，但文件永远是空的
         *  · `logcat -T 1`：`1` 被当成 1970 年时间戳，参数语义错
         *
         * 现在只用最稳的一条路：
         *  · `logcat -t 0` 先取一次当前缓冲（-d 语义：读完就退出）
         *  · 再开常驻进程跟随新日志，stdout 逐行 append 到我们自己 File
         *  · 文件在 app 私有目录，权限天然没问题
         *  · 每 20 行 flush，崩溃/被杀也不丢
         */
        runCatching { file.parentFile?.mkdirs() }
        /**
         * 用户口径（2026-11-27）**不要再灌旧日志**。
         *
         * 修的问题（用户原话）：「我把日志开关打开，瞬间就有个 25K 的日志，
         * 那能对么，我还啥也没干呢」。
         *
         * 根因：这里用 `logcat -d -t 2000` 抓了「最近 2000 行」，
         * 那是缓冲里**之前的**记录（上一次播放、甚至别的操作），
         * 和本次开启毫无关系 —— 25K 全是历史噪音。
         *
         * 现在：只建空文件，内容完全来自「开启之后」的新日志。
         * 这样导出的日志 = 本次实际发生的事，不多一行。
         */
        val from = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        runCatching {
            file.writeText("$from [session-open] pid=${Process.myPid()} API=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL}\n")
        }

        // ② 开常驻进程持续跟随（只跟新日志）
        val process = runCatching {
            /**
             * 用户口径（2026-12-23）**不要给 logcat 传 `-T` 时间**。
             *
             * 部分 ROM（Android 17 / 荣耀 MagicOS）解析不了带年份的 `yyyy-MM-dd HH:mm:ss.SSS`，
             * logcat 直接退出 → 日志文件永远 0 字节。所以改成不带 `-T`：
             * logcat 从头跟随，Kotlin 侧按时间戳字符串过滤出 `>= from` 的行。
             */
            ProcessBuilder(listOf("logcat", "-v", "threadtime,year") + filter)
                .redirectErrorStream(true).start()
        }.onFailure {
            Log.w(TAG, "log recorder (pid filter) unavailable", it)
        }.getOrNull() ?: runCatching {
            ProcessBuilder(listOf("logcat", "-v", "threadtime,year") + FALLBACK_FILTER)
                .redirectErrorStream(true).start()
        }.onFailure {
            Log.w(TAG, "log recorder unavailable", it)
        }.getOrNull() ?: return file.isFile

        recorder = process
        sessionFile = file

        Thread({
            var lineCount = 0
            runCatching {
                var written = file.length()
                val limit = 8L * 1024 * 1024
                process.inputStream.bufferedReader().useLines { lines ->
                    java.io.FileWriter(file, true).use { out ->
                        for (line in lines) {
                            val isOlderStamped = DAY.matches(line.take(10)) && line.length >= 23 && line.take(23) < from
                            if (isOlderStamped) continue
                            val isAppTag = ETKN_TAG_LINE.containsMatchIn(line)
                            if (isAppTag) continue
                            synchronized(writeLock) {
                                out.write(line)
                                out.write("\n")
                                written += line.length + 1
                                lineCount++
                                if (lineCount <= 30 || lineCount % 20 == 0) out.flush()
                            }
                            if (written >= limit) break
                        }
                        out.flush()
                    }
                }
                val code = runCatching { process.waitFor() }.getOrNull()
                synchronized(writeLock) { file.appendText("[logcat-exit] code=$code lines=$lineCount\n") }
            }.onFailure {
                Log.w(TAG, "log writer stopped", it)
                runCatching { file.appendText("[logcat-error] ${it.message}\n") }
            }
        }, "etkn-log-writer").start()

        /**
         * 防止「打开后文件是空的」再次发生：
         * 起线程后 1.5 秒回读一次文件大小，写进 crash.log 备查。
         */
        Thread({
            Thread.sleep(1_500)
            Log.i(TAG, "log session size after 1.5s = ${file.length()} bytes")
            /**
             * 荣耀 Android 17 上第三方 App 的 logcat 进程可能挂着但吐 0 行。
             * 这里在 logcat 还没写出任何正文（文件里只有 session-open 那一行）时，
             * 另起一次短探针 `logcat -d -t 5` 记录退出码与输出摘要，方便判断是「被系统禁了」还是「在跑没输出」。
             */
            if (file.length() < 200) {
                runCatching {
                    val probe = ProcessBuilder("logcat", "-d", "-t", "5").redirectErrorStream(true).start()
                    val code = runCatching { probe.waitFor() }.getOrNull()
                    val sample = probe.inputStream.bufferedReader().let { r ->
                        val sb = StringBuilder()
                        var n = 0
                        while (n < 5) {
                            val l = r.readLine() ?: break
                            sb.append(l).append(' ')
                            n++
                        }
                        sb.toString()
                    }
                    record("logcat-probe", "code=$code out=${sample.take(300)}")
                }.onFailure { record("logcat-probe", "failed: ${it.message}") }
            }
        }, "etkn-log-check").start()

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val head = "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} ${Process.myPid()} ${Process.myTid()} F JavaCrash: "
                File(dir, CRASH).appendText(Log.getStackTraceString(error).lineSequence().filter { it.isNotBlank() }
                    .joinToString("\n", postfix = "\n") { head + "[${thread.name}] " + it })
            }
            previous?.uncaughtException(thread, error)
        }
        Log.i(TAG, "start ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${Build.MANUFACTURER} ${Build.MODEL} API ${Build.VERSION.SDK_INT}")
        // Native crashes / ANRs of earlier runs (no Java handler sees them): from Android's exit records.
        Thread({ ExitRecords.record(context.applicationContext, File(dir, CRASH)) }, "etkn-exit-records").start()
        return true
    }

    /** 关掉录制进程（开关关闭时调用）。日志文件保留，供导出/查看。 */
    private fun stopSession() {
        runCatching { recorder?.destroy() }
        recorder = null
        sessionFile = null
    }

    /**
     * The last lines a dead process of this app left in the system log buffer, in the recorder's
     * format and filter: the recorder dies with the process and usually misses exactly these.
     */
    internal fun processLog(pid: Int): List<String> = runCatching {
        val process = ProcessBuilder(listOf("logcat", "-d", "-v", "threadtime,year", "--pid=$pid", "-t", "300"))
            .redirectErrorStream(true).start()
        val lines = process.inputStream.bufferedReader().use { it.readLines() }
        process.waitFor(5, TimeUnit.SECONDS)
        lines.filter { DAY.matches(it.take(10)) }
    }.getOrDefault(emptyList())

    /**
     * 用户口径（2026-11-26）**列出本次+历史的日志会话文件**（新的在前）。
     *
     * 开关模式下每次打开开关生成一个 exo_log_*.log，
     * 导出页就按这个列表展示，每个可单独导出。
     */
    fun sessionFiles(context: Context): List<File> =
        directory(context).listFiles()
            ?.filter { it.isFile && it.name.startsWith("exo_log_") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

    /** 导出指定日志文件到用户选的位置（自动脱敏）。 */
    fun exportFile(context: Context, target: Uri, file: File) {
        val text = runCatching { file.readText() }.getOrDefault("")
        val head = buildString {
            header(context, this)
            appendLine()
            appendLine("== ${file.name} ==")
        }
        val output = context.contentResolver.openOutputStream(target, "wt") ?: error("无法写入所选位置")
        output.use { it.write(redact(head + text).toByteArray()) }
    }

    /** Days that have log lines, newest first. */
    fun days(context: Context): List<LocalDate> {
        val seen = HashSet<String>()
        for (file in files(directory(context))) file.forEachLine { line -> DAY.find(line.take(10))?.let { seen += it.value } }
        return seen.sortedDescending().mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
    }

    fun fileName(day: LocalDate): String = "etkn-mobile-log-$day.txt"

    /** Writes [day] between [fromHour] (inclusive) and [toHour] (exclusive), redacted; call off the main thread. */
    fun export(context: Context, target: Uri, day: LocalDate, fromHour: Int, toHour: Int) {
        val prefix = day.toString()
        val text = buildString {
            header(context, this)
            appendLine()
            appendLine("== $prefix ${"%02d:00".format(fromHour)}–${"%02d:00".format(toHour)} ==")
            val lines = files(directory(context)).flatMap { file -> file.readLines().filter { it.startsWith(prefix) } }
            lines.filter { (it.substring(11, minOf(13, it.length)).toIntOrNull() ?: -1) in fromHour until toHour }
                .distinct() // a dead process's last lines may be in both app.log and crash.log
                .sortedBy { it.take(23) }
                /**
                 * 用户口径（2026-11-26）**按 PID 全量抓之后，导出时要滤掉系统噪音**。
                 *
                 * 抓取改成 `--pid` 之后，本进程的日志全进来了（包括各库的 info/warn），
                 * 但同时也会混入大量与本应用无关的系统刷屏，例如：
                 *   · OplusDisplayModeManager / OplusBracketLog / OplusSfNotifier 等 OPPO 厂商日志
                 *   · AudioTrackExtImpl / ashmem / SchedAssist 这类平台噪音
                 *   · ExoPlayer / mpv 内部的逐帧 debug（warn 以下的都不进）
                 *
                 * 保留原则（宁可多留，不可漏掉排查线索）：
                 *  ① 所有 `I/W/E ETKN…` 标签 —— 我们自己的诊断主线，必留
                 *  ② 所有 `E`/`F` 级别的行 —— 任何报错都可能是线索，必留
                 *  ③ 播放器内核相关（mpv / ExoPlayer / MediaCodec / Codec2 / c2.）的 W 及以上
                 *  其余丢弃。
                 */
                .filter { line -> keepLine(line) }
                .forEach(::appendLine)
        }
        val output = context.contentResolver.openOutputStream(target, "wt") ?: error("无法写入所选位置")
        output.use { it.write(redact(text).toByteArray()) }
    }

    /**
     * Deletes everything; the live file is truncated in place because the recorder keeps it open.
     *
     * 2026-12-03（#364）**不能删掉正在写的 `sessionFile`**。
     *
     * 原来 `filter { it.name != LOG }` 会把当前会话文件一起删掉 ——
     * 但那个文件正被写入端持有句柄（`FileOutputStream` 没关），
     * 删掉名字后继续写，日志实际上写进了「已删除的 inode」：
     * 用户在日志页点「清空」，之后的日志全丢，导出也看不到。
     *
     * 现在：保留当前会话文件，改成**就地清空**（truncate），句柄仍然有效。
     */
    fun clear(context: Context) {
        val dir = directory(context)
        val activeName = sessionFile?.name
        dir.listFiles()
            ?.filter { it.name != LOG && it.name != activeName }
            ?.forEach { it.delete() }
        runCatching { File(dir, LOG).writeText("") }
        sessionFile?.let { runCatching { it.writeText("") } }
    }

    /** Device facts that explain playback failures: decoders, HDR, recent abnormal exits. */
    private fun header(context: Context, out: StringBuilder) = with(out) {
        appendLine("OSM ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        append("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
        if (Build.VERSION.SDK_INT >= 31) append(" · ${Build.SOC_MODEL}")
        appendLine(" · HDR ${hdr(context)}")
        decoders(this)
        if (Build.VERSION.SDK_INT >= 30) exits(context, this)
    }

    private fun hdr(context: Context): String = runCatching {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        @Suppress("DEPRECATION")
        val types = display.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
        types.joinToString("/") { type ->
            when (type) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "DV"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                else -> type.toString()
            }
        }.ifEmpty { "none" }
    }.getOrDefault("?")

    /** Hardware decoders for disc/remux formats, one line per media type. */
    private fun decoders(out: StringBuilder) = runCatching {
        val byType = sortedMapOf<String, MutableList<String>>()
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (info.isEncoder || (Build.VERSION.SDK_INT >= 29 && !info.isHardwareAccelerated && !info.isVendor)) continue
            for (type in info.supportedTypes) {
                if (type.lowercase(Locale.ROOT) !in WATCHED) continue
                val profiles = runCatching { info.getCapabilitiesForType(type).profileLevels.map { it.profile }.distinct().joinToString(",") }.getOrDefault("")
                byType.getOrPut(type) { mutableListOf() } += if (profiles.isEmpty()) info.name else "${info.name}[$profiles]"
            }
        }
        byType.forEach { (type, names) -> out.appendLine("$type: ${names.joinToString(" ")}") }
    }

    @RequiresApi(30)
    private fun exits(context: Context, out: StringBuilder) {
        runCatching {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .filter(ExitRecords::abnormal)
                .forEach { out.appendLine("exit ${stamp.format(Date(it.timestamp))} ${ExitRecords.label(it)} status=${it.status} ${it.description.orEmpty()}") }
        }
    }

    /** Removes credentials: whole URL query strings and any token-like key/value. */
    fun redact(text: String): String = text
        .replace(URL_QUERY, "$1?…")
        .replace(SECRET, "$1=…")

    /**
     * 用户口径（2026-11-26）：导出时决定哪些行值得留。
     *
     * 行格式：`2026-11-26 10:22:54.505 32647 32647 I Tag     : message`
     *
     * 为什么不是「只留 error」：改成按 PID 抓之后，本进程会带进大量
     * **平台/厂商层面的 E 级噪音**（实测 OPPO 机器上每几秒就刷一条）：
     * ```
     * E OplusDisplayModeManager: has been initialized.
     * E OplusBracketLog: ... updateHostViewRootIfNeeded, not support ...
     * E AudioTrackExtImpl: get fade type, but return null
     * E SchedAssist: open sharedFd failed with error=Permission denied
     * E ashmem: Pinning is deprecated since Android Q.
     * E OplusPredictiveBackController: NoSuchMethodException
     * E OplusSfNotifier / OplusHdrVideoUIDiming: get parcel data error
     * ```
     * 这些把真正的线索淹没了。所以反过来做：**先丢已知噪音，其余全留**。
     * 丢错了顶多多几行，漏了才是事故 —— 宁可多留。
     */
    private fun keepLine(line: String): Boolean = !NOISE.containsMatchIn(line)

    /**
     * 已知噪音标签（平台/厂商/系统组件），全部丢弃。
     * 只列**确认无用**的，不影响我们判断的；有疑问的一律不列。
     */
    private val NOISE = Regex(
        "\\s[VDIWEF]\\s+(" +
            "Oplus[A-Za-z]*|" +          // OPPO 厂商日志（刷屏主力）
            "SchedAssist|ashmem|" +
            "ActivityThread|OpenGLRenderer|EGL_emulation|" +
            "AudioTrackExtImpl|AudioFlinger|AudioPolicyManager|" +
            "Choreographer|ViewRootImpl|HWUI|libc|Zygote|" +
            "ziparchive|StrictMode|Binder|ProfileInstaller" +
            ")\\s*:",
    )

    private fun cleanup(dir: File) {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(KEEP_DAYS)
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        // 新建会话前最多保留 4 份旧 exo_log_*，加上即将创建的共保留最近 5 份，超出自动覆盖最旧的
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("exo_log_") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(4)
            ?.forEach { it.delete() }
    }

    /** Oldest first: logcat rotation names app.log.N (oldest) … app.log (newest); then crash lines. */
    private fun files(dir: File): List<File> =
        ((FILES downTo 1).map { File(dir, "$LOG.$it") } + File(dir, LOG) + File(dir, CRASH)).filter { it.isFile }

    private fun directory(context: Context) = File(context.filesDir, "logs").apply { mkdirs() }

    private val DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val ETKN_TAG_LINE = Regex("\\s[VDIWEF]\\s+ETKN[^:]*:")
    private val WATCHED = setOf(
        "video/hevc", "video/dolby-vision", "video/avc", "video/av01", "video/x-vnd.on2.vp9",
        "audio/vnd.dts", "audio/vnd.dts.hd", "audio/true-hd", "audio/eac3", "audio/eac3-joc", "audio/ac4",
    )
    private val URL_QUERY = Regex("""((?:https?://|/)[^\s"'<>?]+)\?[^\s"'<>]+""")
    private val SECRET = Regex("""(?i)\b(x-emby-token|x-mediabrowser-token|api_key|access_?token|token|password|pwd|authorization|cookie)\s*[=:]\s*"?[^\s",&;]+"?""")
}
