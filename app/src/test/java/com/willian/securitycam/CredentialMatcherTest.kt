package com.willian.securitycam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialMatcherTest {

    @Test
    fun `matches when username and password are correct`() {
        assertTrue(CredentialMatcher.matches("admin", "hunter2", "admin", "hunter2"))
    }

    @Test
    fun `does not match with wrong username`() {
        assertFalse(CredentialMatcher.matches("wrong", "hunter2", "admin", "hunter2"))
    }

    @Test
    fun `does not match with wrong password`() {
        assertFalse(CredentialMatcher.matches("admin", "wrong", "admin", "hunter2"))
    }

    @Test
    fun `does not match when expected username is empty`() {
        assertFalse(CredentialMatcher.matches("admin", "hunter2", "", "hunter2"))
    }

    @Test
    fun `does not match when expected password is empty`() {
        assertFalse(CredentialMatcher.matches("admin", "hunter2", "admin", ""))
    }

    @Test
    fun `is case sensitive`() {
        assertFalse(CredentialMatcher.matches("Admin", "hunter2", "admin", "hunter2"))
    }

    @Test
    fun `matches non-ascii passwords`() {
        assertTrue(CredentialMatcher.matches("admin", "senhação", "admin", "senhação"))
    }
}
