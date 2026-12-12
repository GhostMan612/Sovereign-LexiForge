// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// sqlite-vec spike: proves the vec0 extension links into the SAME bundled
// SQLite the app uses (androidx.sqlite BundledSQLiteDriver) on a real device,
// that a vec0 virtual table can be created, and that a KNN MATCH query
// returns the nearest neighbours in distance order.
//
// Requires libvec0.so for the device ABI under src/debug/jniLibs (built by
// scripts/sqlite_vec_spike/build_vec0.py). Debug-only on purpose: this is
// spike evidence, not a shipped feature yet.

package com.sovereign.lexiforge

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SqliteVecSpikeTest {
    @Test
    fun vec0LoadsInBundledSqliteAndAnswersKnn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbFile = File(context.cacheDir, "vec-spike-${System.nanoTime()}.db")
        dbFile.delete()
        val driver = BundledSQLiteDriver()
        // With extractNativeLibs=false (AGP default) the .so is not on disk:
        // Android's linker loads it straight from the APK via the "!/" path
        // syntax that System.loadLibrary itself uses. A bare "vec0" would be
        // handed to dlopen, which does not search the APK. The extension file
        // is libvec0.so, whose default entry-point derivation would look for
        // sqlite3_vec0_init, so name the real entry point explicitly.
        val abi = android.os.Build.SUPPORTED_ABIS.first()
        val vecLib = "${context.applicationInfo.sourceDir}!/lib/$abi/libvec0.so"
        driver.addExtension(vecLib, "sqlite3_vec_init")
        try {
            driver.open(dbFile.absolutePath).use { connection ->
                connection.prepare("CREATE VIRTUAL TABLE v USING vec0(embedding float[4])").use { it.step() }
                connection.prepare(
                    "INSERT INTO v(rowid, embedding) VALUES " +
                        "(1, '[1,0,0,0]'), (2, '[0,1,0,0]'), (3, '[0.9,0.1,0,0]')",
                ).use { it.step() }
                connection.prepare(
                    "SELECT rowid, distance FROM v WHERE embedding MATCH '[1,0,0,0]' " +
                        "ORDER BY distance LIMIT 2",
                ).use { statement ->
                    assertTrue("KNN returned no rows", statement.step())
                    assertEquals("exact match first", 1L, statement.getLong(0))
                    val d1 = statement.getDouble(1)
                    assertTrue("nearest distance must be ~0, was $d1", d1 < 0.01)
                    assertTrue(statement.step())
                    assertEquals("near neighbour second", 3L, statement.getLong(0))
                    val d3 = statement.getDouble(1)
                    assertTrue("near neighbour must be farther than exact, was $d3", d3 > d1)
                    assertFalse("LIMIT 2 must stop after two rows", statement.step())
                }
            }
        } finally {
            dbFile.delete()
        }
    }
}
