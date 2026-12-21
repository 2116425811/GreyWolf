package com.example.pachong.data

import android.webkit.CookieManager

/**
 * 抖音登录态（WebView Cookie）。
 * 登录页和解析用的 WebView 共用系统 CookieManager，登录一次全局生效。
 */
object DouyinSession {

    /** Cookie 里是否已有登录凭证（sessionid 一般为 HttpOnly，document.cookie 里不一定能看到） */
    fun isLoggedIn(): Boolean = try {
        val cookie = CookieManager.getInstance().getCookie("https://www.douyin.com/").orEmpty()
        cookie.contains("sessionid=") || cookie.contains("login_time=")
    } catch (_: Throwable) {
        false
    }

    /** 把内存中的 Cookie 写盘，避免进程被杀后丢失登录态 */
    fun flush() {
        try {
            CookieManager.getInstance().flush()
        } catch (_: Throwable) {
        }
    }
}