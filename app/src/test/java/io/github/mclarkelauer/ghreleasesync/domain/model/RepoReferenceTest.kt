package io.github.mclarkelauer.ghreleasesync.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoReferenceTest {

    private fun assertRef(input: String, owner: String, name: String) {
        val ref = RepoReference.parse(input)
        assertEquals("parsing \"$input\"", RepoRef(SourceType.GITHUB, owner, name, ref?.isPlainName ?: false), ref)
    }

    private fun assertRejected(input: String) {
        assertNull("expected \"$input\" to be rejected", RepoReference.parse(input))
    }

    @Test
    fun `plain owner slash name`() {
        assertRef("mclarkelauer/gh-release-sync", "mclarkelauer", "gh-release-sync")
        assertRef("  octo-org/my_repo.js \n", "octo-org", "my_repo.js")
        assertTrue(RepoReference.parse("a/b")!!.isPlainName)
    }

    @Test
    fun `plain owner backslash name`() {
        assertRef("mclarkelauer\\gh-release-sync", "mclarkelauer", "gh-release-sync")
        assertTrue(RepoReference.parse("mclarkelauer\\gh-release-sync")!!.isPlainName)
    }

    @Test
    fun `plain name tolerates trailing slash and git suffix`() {
        assertRef("owner/repo/", "owner", "repo")
        assertRef("owner/repo.git", "owner", "repo")
    }

    @Test
    fun `case is preserved`() {
        assertRef("Mclarkelauer/GH-Release-Sync", "Mclarkelauer", "GH-Release-Sync")
        assertRef("HTTPS://GitHub.COM/Owner/Repo", "Owner", "Repo")
    }

    @Test
    fun `https and http urls`() {
        assertRef("https://github.com/mclarkelauer/gh-release-sync", "mclarkelauer", "gh-release-sync")
        assertRef("http://github.com/owner/repo", "owner", "repo")
        assertFalse(RepoReference.parse("https://github.com/owner/repo")!!.isPlainName)
    }

    @Test
    fun `urls without scheme or with www`() {
        assertRef("github.com/owner/repo", "owner", "repo")
        assertRef("www.github.com/owner/repo", "owner", "repo")
        assertRef("https://www.github.com/owner/repo", "owner", "repo")
        assertFalse(RepoReference.parse("github.com/owner/repo")!!.isPlainName)
    }

    @Test
    fun `trailing slash git suffix query and fragment`() {
        assertRef("https://github.com/owner/repo/", "owner", "repo")
        assertRef("https://github.com/owner/repo.git", "owner", "repo")
        assertRef("https://github.com/owner/repo?tab=readme-ov-file", "owner", "repo")
        assertRef("https://github.com/owner/repo#readme", "owner", "repo")
        assertRef("https://github.com/owner/repo/?a=1#b", "owner", "repo")
        assertRef("github.com/owner/repo?x=y", "owner", "repo")
    }

    @Test
    fun `deeper paths`() {
        assertRef("https://github.com/owner/repo/releases", "owner", "repo")
        assertRef("https://github.com/owner/repo/releases/tag/v1.2", "owner", "repo")
        assertRef("https://github.com/owner/repo/releases/latest", "owner", "repo")
        assertRef("https://github.com/owner/repo/tree/main/src/app", "owner", "repo")
        assertRef("https://github.com/owner/repo/blob/main/README.md#L10", "owner", "repo")
    }

    @Test
    fun `ssh remotes`() {
        assertRef("git@github.com:owner/repo.git", "owner", "repo")
        assertRef("git@github.com:owner/repo", "owner", "repo")
        assertRef("ssh://git@github.com/owner/repo.git", "owner", "repo")
        assertFalse(RepoReference.parse("git@github.com:owner/repo.git")!!.isPlainName)
    }

    @Test
    fun `user info and port in urls`() {
        assertRef("https://user@github.com/owner/repo", "owner", "repo")
        assertRef("https://github.com:443/owner/repo", "owner", "repo")
    }

    @Test
    fun `other hosts are rejected`() {
        assertRejected("https://gitlab.com/owner/repo")
        assertRejected("gitlab.com/owner/repo")
        assertRejected("https://codeberg.org/owner/repo")
        assertRejected("git@gitlab.com:owner/repo.git")
        assertRejected("https://gist.github.com/owner/abc123")
        assertRejected("https://api.github.com/repos/owner/repo")
        assertRejected("https://github.com.evil.example/owner/repo")
        assertRejected("https://evil.example/github.com/owner/repo")
    }

    @Test
    fun `unsupported schemes are rejected`() {
        assertRejected("ftp://github.com/owner/repo")
        assertRejected("javascript://github.com/owner/repo")
    }

    @Test
    fun `incomplete input is rejected`() {
        assertRejected("")
        assertRejected("   ")
        assertRejected("repo")
        assertRejected("owner/")
        assertRejected("/repo")
        assertRejected("https://github.com")
        assertRejected("https://github.com/")
        assertRejected("https://github.com/owner")
        assertRejected("github.com/owner/")
        assertRejected("git@github.com:owner")
    }

    @Test
    fun `more than two segments without a host is rejected`() {
        assertRejected("a/b/c")
        assertRejected("owner/repo/releases")
    }

    @Test
    fun `inner whitespace is rejected`() {
        assertRejected("owner / repo")
        assertRejected("my owner/repo")
        assertRejected("https://github.com/owner/re po")
    }

    @Test
    fun `invalid owners are rejected`() {
        assertRejected("-owner/repo")
        assertRejected("owner-/repo")
        assertRejected("ow--ner/repo")
        assertRejected("ow_ner/repo")
        assertRejected("ow.ner/repo")
        assertRejected("${"a".repeat(40)}/repo")
        assertRef("${"a".repeat(39)}/repo", "a".repeat(39), "repo")
        assertRef("a-b-c/repo", "a-b-c", "repo")
    }

    @Test
    fun `invalid repo names are rejected`() {
        assertRejected("owner/.")
        assertRejected("owner/..")
        assertRejected("owner/.git")
        assertRejected("owner/re\$po")
        assertRejected("owner/repo!")
        assertRejected("owner/${"r".repeat(101)}")
        assertRef("owner/${"r".repeat(100)}", "owner", "r".repeat(100))
        assertRef("owner/.github", "owner", ".github")
        assertRef("owner/a_b-c.d", "owner", "a_b-c.d")
    }

    @Test
    fun `github site pages are not owners`() {
        assertRejected("https://github.com/settings/profile")
        assertRejected("https://github.com/orgs/some-org")
        assertRejected("https://github.com/topics/android")
        assertRejected("https://github.com/search?q=foo")
        assertRejected("https://github.com/marketplace/actions/checkout")
    }

    @Test
    fun `full name joins owner and name`() {
        assertEquals("owner/repo", RepoReference.parse("https://github.com/owner/repo")!!.fullName)
    }
}
