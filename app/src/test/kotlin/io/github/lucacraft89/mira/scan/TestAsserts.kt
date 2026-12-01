// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import org.junit.Assert

// kotlin.test-style helpers (message last) on top of plain JUnit 4.

fun <T> assertEquals(expected: T, actual: T, message: String? = null) = Assert.assertEquals(message, expected, actual)

fun assertTrue(actual: Boolean, message: String? = null) = Assert.assertTrue(message, actual)

fun assertFalse(actual: Boolean, message: String? = null) = Assert.assertFalse(message, actual)

fun assertNull(actual: Any?, message: String? = null) = Assert.assertNull(message, actual)

fun assertNotNull(actual: Any?, message: String? = null) = Assert.assertNotNull(message, actual)
