package net.hanggok.dgbus.store

import net.hanggok.dgbus.api.DgbusHttpException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DescribeFailureTest {
    @Test
    fun serverErrorsAreOneLine() {
        assertEquals("서버 응답 오류 (HTTP 502)", describeFailure(DgbusHttpException(502, null, "HTTP 502")))
    }

    @Test
    fun networkErrorsAreOneLine() {
        val text = describeFailure(java.io.IOException("Connection refused"))
        assertEquals("서버 연결 실패: Connection refused", text)
    }

    @Test
    fun bugsKeepTheStack() {
        val text = describeFailure(IllegalStateException("boom"))
        assertTrue(text.startsWith("java.lang.IllegalStateException: boom"))
        assertTrue(text.lines().size > 1)
    }
}
