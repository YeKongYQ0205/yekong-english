package io.github.wordbar.data

import org.junit.Assert.*
import org.junit.Test

// 来源不合法时应直接拒绝，不能继续向系统查询读写权限。
class DocumentAccessTest {
    @Test fun rejectNonContentOrMissingAuthorityBeforeCheckingPermission() {
        for ((scheme, authority) in listOf("file" to "local", "https" to "example.org",
            null to null, "content" to "", "content" to null, "content" to "  ")) {
            assertThrows(IllegalArgumentException::class.java) {
                checkDocumentAccess(scheme, authority) { error("must reject before checking grants") }
            }
        }
    }

    @Test fun onlyGrantedContentIsAccepted() {
        assertThrows(IllegalArgumentException::class.java) {
            checkDocumentAccess("content", "provider") { false }
        }
        checkDocumentAccess("content", "provider") { true }
    }
}
