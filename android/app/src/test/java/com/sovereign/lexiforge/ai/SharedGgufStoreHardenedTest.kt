// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import androidx.documentfile.provider.DocumentFile
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InputStream
import java.time.Instant

/**
 * Hardened status quo (global shared GGUF path, adopted 7 Dec 2026):
 * D9 convergence hint, D10 rename-resilient resolution, D11
 * grant-recovery candidate selection, D12 rescan-rebuild, D13
 * deletion-guard leases. All pure — no Android calls — so it runs on
 * the JVM. The SAF enumeration + picker + grant calls only run on a
 * device (see docs/shared-gguf-store-device-checks.md; device legs
 * T1/T2/T7 are untested on this VM).
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class SharedGgufStoreHardenedTest {

    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)
    private val shaC = "c".repeat(64)

    private fun entry(file: String, sha: String, verifiedAt: String? = null) =
        SharedModelEntry(
            file = file,
            name = null,
            sourceUrl = null,
            sha256 = sha,
            paramsB = 0.5,
            quant = "Q4_K_M",
            bytes = 491_400_032L,
            addedBy = "com.sovereign.lexiforge",
            addedAt = "2026-12-06T00:00:00Z",
            verifiedAt = verifiedAt,
        )

    private fun scanned(file: String, sha: String) =
        SharedModelIndex.ScannedFile(
            file = file,
            name = null,
            sourceUrl = null,
            sha256 = sha,
            paramsB = 0.5,
            quant = "Q4_K_M",
            bytes = 491_400_032L,
            addedBy = null,
            addedAt = null,
        )

    private fun lease(pkg: String, file: String, lastOpen: String) =
        SharedModelLease(pkg, file, lastOpen)

    // ---- D9 convergence hint ----

    @Test
    fun `canonical initial URI names the Documents shared folder`() {
        assertEquals(
            "content://com.android.externalstorage.documents/document/primary%3ADocuments%2F.Sovereign_GGUFs",
            SharedGgufStore.CANONICAL_INITIAL_URI_STRING,
        )
    }

    // ---- D10 document IDs ----

    @Test
    fun `tree URI yields its document ID decoded`() {
        assertEquals(
            "primary:Documents",
            SharedGgufStore.documentIdFromTreeUriString(
                "content://com.android.externalstorage.documents/tree/primary%3ADocuments",
            ),
        )
        assertEquals(
            "primary:Documents/.Sovereign_GGUFs",
            SharedGgufStore.documentIdFromTreeUriString(
                "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2F.Sovereign_GGUFs",
            ),
        )
    }

    @Test
    fun `a document URI is not a tree URI`() {
        assertNull(
            SharedGgufStore.documentIdFromTreeUriString(
                "content://com.android.externalstorage.documents/document/primary%3ADocuments%2F.Sovereign_GGUFs",
            ),
        )
        assertNull(SharedGgufStore.documentIdFromTreeUriString(""))
        assertNull(
            SharedGgufStore.documentIdFromTreeUriString(
                "content://com.android.externalstorage.documents/tree/",
            ),
        )
    }

    // ---- D11 grant-recovery candidate selection ----

    @Test
    fun `only the canonical parent and its subfolders qualify`() {
        assertTrue(SharedGgufStore.isCanonicalParentDocumentId("primary:Documents"))
        assertTrue(SharedGgufStore.isCanonicalParentDocumentId("primary:Documents/.Sovereign_GGUFs"))
        assertFalse(SharedGgufStore.isCanonicalParentDocumentId("primary:Download"))
        assertFalse(SharedGgufStore.isCanonicalParentDocumentId("primary:"))
        assertFalse(SharedGgufStore.isCanonicalParentDocumentId("primary:Documents2"))
    }

    @Test
    fun `recovery prefers the canonical parent over a subfolder`() {
        val parent = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val subfolder = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2F.Sovereign_GGUFs"
        assertEquals(parent, SharedGgufStore.pickRecoveryCandidate(listOf(subfolder, parent)))
    }

    @Test
    fun `recovery accepts a subfolder when the parent grant is absent`() {
        val subfolder = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2F.Sovereign_GGUFs"
        assertEquals(subfolder, SharedGgufStore.pickRecoveryCandidate(listOf(subfolder)))
    }

    @Test
    fun `recovery rejects unrelated grants and document grants`() {
        val download = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
        val root = "content://com.android.externalstorage.documents/tree/primary%3A"
        val document = "content://com.android.externalstorage.documents/document/primary%3ADocuments"
        assertNull(SharedGgufStore.pickRecoveryCandidate(listOf(download, root, document)))
        assertNull(SharedGgufStore.pickRecoveryCandidate(emptyList()))
    }

    // ---- D12 rescan-rebuild ----

    @Test
    fun `rebuild drops entries for files the scan did not see`() {
        val existing = SharedModelIndex(1, null, null, listOf(entry("a.gguf", shaA), entry("gone.gguf", shaB)))
        val rebuilt = SharedModelIndex.rebuild(existing, listOf(scanned("a.gguf", shaA)), "app")
        assertEquals(listOf("a.gguf"), rebuilt.models.map { it.file })
    }

    @Test
    fun `rebuild keeps verifiedAt per sha and adds scanned files`() {
        val existing = SharedModelIndex(
            1, null, null,
            listOf(entry("a.gguf", shaA, "2026-12-06T00:00:00Z")),
        )
        val rebuilt = SharedModelIndex.rebuild(
            existing,
            listOf(scanned("a.gguf", shaA), scanned("b.gguf", shaB)),
            "app",
        )
        assertEquals(2, rebuilt.models.size)
        assertEquals("2026-12-06T00:00:00Z", rebuilt.models.first { it.file == "a.gguf" }.verifiedAt)
        assertNull(rebuilt.models.first { it.file == "b.gguf" }.verifiedAt)
    }

    @Test
    fun `rebuild keeps leases for files still present and drops the rest`() {
        val existing = SharedModelIndex(
            1, null, null,
            listOf(entry("a.gguf", shaA), entry("gone.gguf", shaB)),
            leases = listOf(
                lease("com.sovereign.lexiforge", "a.gguf", "2026-12-07T00:00:00Z"),
                lease("com.sovereign.lexiforge", "gone.gguf", "2026-12-07T00:00:00Z"),
            ),
        )
        val rebuilt = SharedModelIndex.rebuild(existing, listOf(scanned("a.gguf", shaA)), "app")
        assertEquals(listOf("a.gguf"), rebuilt.leases.map { it.file })
    }

    // ---- D13 leases: write/refresh ----

    @Test
    fun `refreshLease adds one lease per package and file and refreshes it`() {
        val empty = SharedModelIndex.empty("app")
        val first = SharedModelIndex.refreshLease(empty, "com.sovereign.lexiforge", "a.gguf", "2026-12-06T00:00:00Z")
        assertEquals(1, first.leases.size)
        val refreshed = SharedModelIndex.refreshLease(first, "com.sovereign.lexiforge", "a.gguf", "2026-12-07T00:00:00Z")
        assertEquals(1, refreshed.leases.size)
        assertEquals("2026-12-07T00:00:00Z", refreshed.leases.single().lastOpen)
        val secondApp = SharedModelIndex.refreshLease(refreshed, "com.huntingdog", "a.gguf", "2026-12-07T00:00:00Z")
        assertEquals(2, secondApp.leases.size)
    }

    @Test
    fun `leases round-trip through serialize and parse`() {
        val index = SharedModelIndex(
            1, "2026-12-07T00:00:00Z", "com.sovereign.lexiforge",
            listOf(entry("a.gguf", shaA)),
            leases = listOf(lease("com.sovereign.lexiforge", "a.gguf", "2026-12-07T00:00:00Z")),
        )
        val parsed = SharedModelIndex.parse(SharedModelIndex.serialize(index))
        assertEquals(index.leases, parsed.leases)
        assertEquals(index.models, parsed.models)
    }

    // ---- D13 leases: 30-day staleness ----

    @Test
    fun `a lease is live within 30 days and stale after`() {
        val now = Instant.parse("2026-12-07T00:00:00Z")
        assertTrue(SharedModelIndex.isLeaseLive(lease("p", "a.gguf", "2026-11-08T00:00:00Z"), now))
        // Exactly 30 days old is stale ("stale after ... 30 days").
        assertFalse(SharedModelIndex.isLeaseLive(lease("p", "a.gguf", "2026-11-07T00:00:00Z"), now))
        assertFalse(SharedModelIndex.isLeaseLive(lease("p", "a.gguf", "2026-11-06T00:00:00Z"), now))
        // Opened in the future (clock skew) counts as live.
        assertTrue(SharedModelIndex.isLeaseLive(lease("p", "a.gguf", "2026-12-08T00:00:00Z"), now))
        // An unparseable timestamp can never be judged live.
        assertFalse(SharedModelIndex.isLeaseLive(lease("p", "a.gguf", "not-a-date"), now))
    }

    @Test
    fun `liveLeases returns only the live leases for the file`() {
        val now = Instant.parse("2026-12-07T00:00:00Z")
        val index = SharedModelIndex(
            1, null, null, listOf(entry("a.gguf", shaA), entry("b.gguf", shaB)),
            leases = listOf(
                lease("com.sovereign.lexiforge", "a.gguf", "2026-12-06T00:00:00Z"),
                lease("com.huntingdog", "a.gguf", "2026-10-01T00:00:00Z"),
                lease("com.sovereign.lexiforge", "b.gguf", "2026-12-06T00:00:00Z"),
            ),
        )
        val live = SharedModelIndex.liveLeases(index, "a.gguf", now)
        assertEquals(listOf("com.sovereign.lexiforge"), live.map { it.packageName })
    }

    // ---- D13 leases: only-copy rule ----

    @Test
    fun `isOnlyCopy is true for a unique sha and false when another file shares it`() {
        val entries = listOf(entry("a.gguf", shaA), entry("b.gguf", shaB))
        assertTrue(SharedModelIndex.isOnlyCopy(entries, "a.gguf"))
        val duplicate = entries + entry("a-copy.gguf", shaA)
        assertFalse(SharedModelIndex.isOnlyCopy(duplicate, "a.gguf"))
        assertFalse(SharedModelIndex.isOnlyCopy(duplicate, "a-copy.gguf"))
    }

    @Test
    fun `a file with no index entry counts as the only copy`() {
        assertTrue(SharedModelIndex.isOnlyCopy(listOf(entry("a.gguf", shaA)), "unknown.gguf"))
        assertTrue(SharedModelIndex.isOnlyCopy(emptyList(), "a.gguf"))
    }

    // ---- D13 leases: corrupt/missing array fallback ----

    @Test
    fun `a missing leases array parses as no leases`() {
        val parsed = SharedModelIndex.parse(
            """{"version":1,"models":[{"file":"a.gguf","sha256":"$shaA"}]}""",
        )
        assertTrue(parsed.leases.isEmpty())
        assertEquals(1, parsed.models.size)
    }

    @Test
    fun `a corrupt leases array parses as no leases and the models still parse`() {
        val parsed = SharedModelIndex.parse(
            """{"version":1,"models":[{"file":"a.gguf","sha256":"$shaA"}],"leases":"not-an-array"}""",
        )
        assertTrue(parsed.leases.isEmpty())
        assertEquals(1, parsed.models.size)
    }

    @Test
    fun `a malformed lease entry is dropped and the good ones survive`() {
        val parsed = SharedModelIndex.parse(
            """{"version":1,"models":[],"leases":[
                {"package":"com.sovereign.lexiforge","file":"a.gguf","last_open":"2026-12-07T00:00:00Z"},
                {"package":"com.huntingdog","file":"b.gguf"},
                {"package":"com.sovereign.lexiforge","file":"c.gguf","last_open":"not-a-date"},
                {"package":"","file":"d.gguf","last_open":"2026-12-07T00:00:00Z"},
                {"package":"com.sovereign.lexiforge","file":"../evil.gguf","last_open":"2026-12-07T00:00:00Z"}
            ]}""",
        )
        assertEquals(1, parsed.leases.size)
        assertEquals("a.gguf", parsed.leases.single().file)
    }

    // ---- D13 leases: removal and merge ----

    @Test
    fun `removeLeasesForFile drops only that file's leases`() {
        val index = SharedModelIndex(
            1, null, null, listOf(entry("a.gguf", shaA)),
            leases = listOf(
                lease("com.sovereign.lexiforge", "a.gguf", "2026-12-07T00:00:00Z"),
                lease("com.huntingdog", "a.gguf", "2026-12-07T00:00:00Z"),
                lease("com.sovereign.lexiforge", "b.gguf", "2026-12-07T00:00:00Z"),
            ),
        )
        val cleaned = SharedModelIndex.removeLeasesForFile(index, "a.gguf", "app")
        assertEquals(listOf("b.gguf"), cleaned.leases.map { it.file })
    }

    @Test
    fun `merge keeps leases from both sides and incoming wins per package and file`() {
        val base = SharedModelIndex(
            1, null, null, listOf(entry("a.gguf", shaA)),
            leases = listOf(
                lease("com.sovereign.lexiforge", "a.gguf", "2026-12-06T00:00:00Z"),
                lease("com.huntingdog", "b.gguf", "2026-12-06T00:00:00Z"),
            ),
        )
        val incoming = SharedModelIndex(
            1, null, null, listOf(entry("c.gguf", shaC)),
            leases = listOf(
                lease("com.sovereign.lexiforge", "a.gguf", "2026-12-07T00:00:00Z"),
                lease("com.memoirforge", "c.gguf", "2026-12-07T00:00:00Z"),
            ),
        )
        val merged = SharedModelIndex.merge(base, incoming, "app")
        assertEquals(3, merged.leases.size)
        val byKey = merged.leases.associateBy { it.packageName to it.file }
        assertEquals("2026-12-07T00:00:00Z", byKey["com.sovereign.lexiforge" to "a.gguf"]?.lastOpen)
        assertEquals("2026-12-06T00:00:00Z", byKey["com.huntingdog" to "b.gguf"]?.lastOpen)
    }

    // ---- Staged install + capped index reads (cancel-residuals follow-up) ----

    @Test
    fun `readCapped returns small content and null past the cap without draining the stream`() {
        assertEquals(
            "abc",
            String(SharedGgufStore.readCapped("abc".byteInputStream(), 8)!!, Charsets.UTF_8),
        )
        val total = 20_000_000
        var readTotal = 0
        val generating = object : InputStream() {
            override fun read(): Int {
                readTotal++
                return if (readTotal <= total) 0 else -1
            }
        }
        assertNull(SharedGgufStore.readCapped(generating, 1_000_000))
        // Bounded: stopped within one chunk past the cap, never drained.
        assertTrue(readTotal <= 1_000_000 + 8192)
        assertTrue(readTotal < total)
    }

    @Test
    fun `publishStaged deletes the existing file only immediately before the rename`() {
        val events = mutableListOf<String>()
        val existing = mockk<DocumentFile>()
        every { existing.isFile } returns true
        every { existing.delete() } answers { events += "delete-existing"; true }
        val published = mockk<DocumentFile>()
        val staged = mockk<DocumentFile>()
        every { staged.renameTo("model.gguf") } answers { events += "rename"; true }
        val folder = mockk<DocumentFile>()
        every { folder.findFile("model.gguf") } returnsMany listOf(existing, published)

        val result = SharedGgufStore.publishStaged(folder, staged, "model.gguf")

        assertEquals(listOf("delete-existing", "rename"), events)
        assertSame(published, result)
    }

    @Test
    fun `publishStaged throws when the rename fails`() {
        val existing = mockk<DocumentFile>()
        every { existing.isFile } returns true
        every { existing.delete() } returns true
        val staged = mockk<DocumentFile>()
        every { staged.renameTo("model.gguf") } returns false
        val folder = mockk<DocumentFile>()
        every { folder.findFile("model.gguf") } returns existing

        try {
            SharedGgufStore.publishStaged(folder, staged, "model.gguf")
            fail("expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("Could not publish model.gguf in the shared folder", expected.message)
        }
    }
}
