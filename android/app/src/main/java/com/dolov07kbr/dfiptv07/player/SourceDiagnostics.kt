package com.dolov07kbr.dfiptv07.player

import com.dolov07kbr.dfiptv07.data.Channel
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.net.ssl.SSLException

/** Проверка только исходного URL канала; адрес и параметры ссылки не записываются в журнал. */
suspend fun diagnoseSource(channel: Channel): String = withContext(Dispatchers.IO) {
    val fallback = "Источник недоступен или формат потока не поддерживается. Попробуйте другой канал или сеть."
    try {
        val url = URL(channel.url)
        if (url.protocol != "http" && url.protocol != "https") return@withContext fallback
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            channel.userAgent?.let { setRequestProperty("User-Agent", it) }
            channel.referrer?.let { setRequestProperty("Referer", it) }
        }
        try {
            when (val status = connection.responseCode) {
                401, 403 -> "Источник отклонил запрос (HTTP $status). Канал может требовать доступа или быть ограничен."
                404, 410 -> "Источник не найден (HTTP $status). Возможно, адрес канала устарел."
                in 400..599 -> "Сервер канала ответил ошибкой HTTP $status. Попробуйте позже или выберите другой канал."
                else -> fallback
            }
        } finally { connection.disconnect() }
    } catch (_: UnknownHostException) {
        "Не удалось найти сервер канала. Проверьте интернет или выберите другой источник."
    } catch (_: SocketTimeoutException) {
        "Сервер канала не ответил вовремя. Попробуйте ещё раз или проверьте сеть."
    } catch (_: SSLException) {
        "Не удалось установить защищённое соединение с источником."
    } catch (_: Exception) {
        fallback
    }
}
