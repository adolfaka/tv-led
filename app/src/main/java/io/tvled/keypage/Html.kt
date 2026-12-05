package io.tvled.keypage

import java.util.Locale

/** The page for the phone: how to get a token, a helper for it, and the form that sends it to the TV. */
internal object Html {
    /** The page's words, in the TV's language (English, or Russian on a Russian TV). */
    class Texts(
        val lang: String,
        val title: String,
        val heading: String,
        val intro: String,
        val haveToken: String,
        val noToken: String,
        val step1: String,
        val step2: String,
        val step3: String,
        val getToken: String,
        val tokenShown: String,
        val tokenLabel: String,
        val send: String,
        val privacy: String,
        val done: String,
        val doneHint: String,
        val notFound: String,
        val expired: String,
    )

    private val EN = Texts(
        lang = "en",
        title = "TV LED: Yandex key",
        heading = "Yandex key for the backlight",
        intro = "The TV controls your lights through the Yandex Smart Home API. It needs an OAuth token with smart home access.",
        haveToken = "<b>Have a token?</b> Paste it below and press “Send”.",
        noToken = "<b>No token? Get one in a minute</b>",
        step1 = """Open <a href="https://oauth.yandex.ru/client/new" target="_blank" rel="noopener">oauth.yandex.ru/client/new</a>, platform: “For API access or debugging”.""",
        step2 = "Under access, pick Smart Home: <code>iot:view</code> and <code>iot:control</code>. Create the app.",
        step3 = "Copy its <b>ClientID</b> here:",
        getToken = "Get the token",
        tokenShown = "Yandex shows the token: copy it and come back to this page.",
        tokenLabel = "OAuth token",
        send = "Send to the TV",
        privacy = "The token only goes to your TV on your home network. The page works for 5 minutes.",
        done = "Done",
        doneHint = "You can close this page and carry on at the TV.",
        notFound = "Not found",
        expired = "The code expired. Open a new one on the TV.",
    )

    private val RU = Texts(
        lang = "ru",
        title = "Подсветка ТВ — ключ Яндекса",
        heading = "Ключ Яндекса для подсветки",
        intro = "Телевизор управляет светильниками через API умного дома Яндекса. Нужен OAuth-токен с правами на умный дом.",
        haveToken = "<b>Уже есть токен?</b> Вставьте его ниже и нажмите «Отправить».",
        noToken = "<b>Нет токена — получить за минуту</b>",
        step1 = """Откройте <a href="https://oauth.yandex.ru/client/new" target="_blank" rel="noopener">oauth.yandex.ru/client/new</a>, тип — «Для доступа к API или отладки».""",
        step2 = "В правах выберите «Умный дом»: <code>iot:view</code> и <code>iot:control</code>. Создайте приложение.",
        step3 = "Скопируйте его <b>ClientID</b> сюда:",
        getToken = "Получить токен",
        tokenShown = "Яндекс покажет токен — скопируйте его и вернитесь на эту страницу.",
        tokenLabel = "OAuth-токен",
        send = "Отправить на телевизор",
        privacy = "Токен уходит только на ваш телевизор в домашней сети. Страница работает 5 минут.",
        done = "Готово",
        doneHint = "Можно закрыть страницу и продолжить на телевизоре.",
        notFound = "Не найдено",
        expired = "Код устарел. Откройте новый на телевизоре.",
    )

    val text: Texts get() = if (Locale.getDefault().language == "ru") RU else EN

    private fun esc(s: String) = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun page(t: Texts, body: String) = """<!DOCTYPE html>
<html lang="${t.lang}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="dark light">
<title>${t.title}</title>
<style>
:root{--bg:#0b0c10;--card:#16181f;--fg:#eceef3;--mut:#9aa0ad;--acc:#7dd3fc;--ok:#4cd68a;--err:#ff6b6b;--line:#262a34}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;padding:20px}
main{max-width:520px;margin:0 auto}h1{font-size:22px;margin:4px 0 2px}p{margin:6px 0}.mut{color:var(--mut);font-size:14px}
.card{background:var(--card);border:1px solid var(--line);border-radius:16px;padding:16px;margin:14px 0}
ol{margin:6px 0;padding-left:22px}li{margin:6px 0}a{color:var(--acc)}code{background:#0006;padding:1px 6px;border-radius:6px;font-size:14px}
label{display:block;font-weight:600;margin:4px 0 8px}
input,textarea{width:100%;background:#0b0c10;color:var(--fg);border:1px solid var(--line);border-radius:12px;padding:12px;font:15px ui-monospace,Menlo,monospace}
textarea{min-height:96px;resize:vertical}
button{width:100%;margin-top:12px;border:0;border-radius:12px;padding:14px;font:600 16px system-ui;background:linear-gradient(90deg,#7dd3fc,#8b5cf6);color:#06121a}
button.sec{background:transparent;color:var(--fg);border:1px solid var(--line)}
.msg{border-radius:12px;padding:12px;margin:12px 0;font-weight:600}.err{background:#ff6b6b22;color:var(--err)}.ok{background:#4cd68a22;color:var(--ok)}
.glow{height:6px;border-radius:6px;background:linear-gradient(90deg,#7dd3fc,#c4b5fd,#8b5cf6);margin-bottom:16px}
</style></head><body><main><div class="glow"></div>$body</main></body></html>"""

    fun form(error: String?): ByteArray {
        val t = text
        return page(
            t,
            """
<h1>${t.heading}</h1>
<p class="mut">${t.intro}</p>
${if (error != null) """<div class="msg err">${esc(error)}</div>""" else ""}
<div class="card">
${t.haveToken}
</div>
<div class="card">
${t.noToken}
<ol>
<li>${t.step1}</li>
<li>${t.step2}</li>
<li>${t.step3}</li>
</ol>
<input id="cid" placeholder="ClientID" autocomplete="off" autocapitalize="off" spellcheck="false">
<button class="sec" type="button" onclick="var c=document.getElementById('cid').value.trim();if(c)window.open('https://oauth.yandex.ru/authorize?response_type=token&amp;client_id='+encodeURIComponent(c),'_blank')">${t.getToken}</button>
<p class="mut">${t.tokenShown}</p>
</div>
<form class="card" method="post" autocomplete="off">
<label for="key">${t.tokenLabel}</label>
<textarea id="key" name="key" placeholder="y0_…" autocapitalize="off" spellcheck="false" required></textarea>
<button type="submit">${t.send}</button>
<p class="mut">${t.privacy}</p>
</form>
"""
        ).toByteArray()
    }

    fun done(message: String): ByteArray {
        val t = text
        return page(
            t,
            """
<h1>${t.done}</h1>
<div class="msg ok">${esc(message)}</div>
<p class="mut">${t.doneHint}</p>
"""
        ).toByteArray()
    }
}
