package xyz.etkn.mobile.data.diagnostics

import android.util.Log

/**
 * 进程内日志包装：同时输出到 Android logcat 和当前诊断日志文件（Diagnostics.record），
 * 解决荣耀 Android 17 (API 37) 拦截第三方 App 读取 logcat 导致日志缺失的问题。
 */
object AppLog {
    fun v(tag: String, msg: String, tr: Throwable? = null): Int {
        Diagnostics.record('V', tag, msg, tr)
        return if (tr == null) Log.v(tag, msg) else Log.v(tag, msg, tr)
    }

    fun d(tag: String, msg: String, tr: Throwable? = null): Int {
        Diagnostics.record('D', tag, msg, tr)
        return if (tr == null) Log.d(tag, msg) else Log.d(tag, msg, tr)
    }

    fun i(tag: String, msg: String, tr: Throwable? = null): Int {
        Diagnostics.record('I', tag, msg, tr)
        return if (tr == null) Log.i(tag, msg) else Log.i(tag, msg, tr)
    }

    fun w(tag: String, msg: String, tr: Throwable? = null): Int {
        Diagnostics.record('W', tag, msg, tr)
        return if (tr == null) Log.w(tag, msg) else Log.w(tag, msg, tr)
    }

    fun w(tag: String, tr: Throwable): Int {
        Diagnostics.record('W', tag, "", tr)
        return Log.w(tag, tr)
    }

    fun e(tag: String, msg: String, tr: Throwable? = null): Int {
        Diagnostics.record('E', tag, msg, tr)
        return if (tr == null) Log.e(tag, msg) else Log.e(tag, msg, tr)
    }

    fun wtf(tag: String, msg: String, tr: Throwable? = null): Int {
        Diagnostics.record('F', tag, msg, tr)
        return if (tr == null) Log.wtf(tag, msg) else Log.wtf(tag, msg, tr)
    }

    fun getStackTraceString(tr: Throwable?): String = Log.getStackTraceString(tr)
}
