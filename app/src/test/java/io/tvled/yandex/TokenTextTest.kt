package io.tvled.yandex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TokenTextTest {
    private val token = "y0_AgAAAAAAbCdEfGhIjKlMnOpQrStUvWxYz-12_3"

    @Test fun plainToken() = assertEquals(token, TokenText.clean("  $token\n"))
    @Test fun withPrefix() = assertEquals(token, TokenText.clean("OAuth $token"))
    @Test fun bearer() = assertEquals(token, TokenText.clean("Bearer $token"))

    @Test fun fromTheRedirectUrl() = assertEquals(
        token,
        TokenText.clean("https://oauth.yandex.ru/verification_code#access_token=$token&token_type=bearer&expires_in=31536000"),
    )

    @Test fun tooShort() = assertNull(TokenText.clean("abc123"))
    @Test fun notAToken() = assertNull(TokenText.clean("hello, this is not a token at all!"))
    @Test fun empty() = assertNull(TokenText.clean(""))
}
