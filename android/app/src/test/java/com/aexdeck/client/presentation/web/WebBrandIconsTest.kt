package com.aexdeck.client.presentation.web

import com.aexdeck.client.domain.model.ChromeProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebBrandIconsTest {

  @Test
  fun `resolveWebBrandKey matches all default presets and common subdomains`() {
    assertEquals(WebBrandKey.YOUTUBE, resolveWebBrandKey("https://www.youtube.com"))
    assertEquals(WebBrandKey.YOUTUBE, resolveWebBrandKey("https://music.youtube.com/watch?v=1"))
    assertEquals(WebBrandKey.YOUTUBE, resolveWebBrandKey("https://youtu.be/abc"))
    assertEquals(WebBrandKey.FACEBOOK, resolveWebBrandKey("https://m.facebook.com"))
    assertEquals(WebBrandKey.X, resolveWebBrandKey("https://x.com/home"))
    assertEquals(WebBrandKey.X, resolveWebBrandKey("https://twitter.com/explore"))
    assertEquals(WebBrandKey.INSTAGRAM, resolveWebBrandKey("https://www.instagram.com"))
    assertEquals(WebBrandKey.GITHUB, resolveWebBrandKey("https://github.com/ardinal"))
    assertEquals(WebBrandKey.CHATGPT, resolveWebBrandKey("https://chatgpt.com"))
    assertEquals(WebBrandKey.CHATGPT, resolveWebBrandKey("https://chat.openai.com"))
    assertEquals(WebBrandKey.GEMINI, resolveWebBrandKey("https://gemini.google.com"))
    assertEquals(WebBrandKey.GMAIL, resolveWebBrandKey("https://mail.google.com/mail/u/0/"))
  }

  @Test
  fun `resolveWebBrandKey matches bare domains and bonus sites and returns null for unknown hosts`() {
    assertEquals(WebBrandKey.SPOTIFY, resolveWebBrandKey("open.spotify.com"))
    assertEquals(WebBrandKey.WHATSAPP, resolveWebBrandKey("web.whatsapp.com"))
    assertEquals(WebBrandKey.CLAUDE, resolveWebBrandKey("https://claude.ai/new"))
    assertEquals(WebBrandKey.GOOGLE_DRIVE, resolveWebBrandKey("https://drive.google.com"))
    assertEquals(WebBrandKey.GOOGLE, resolveWebBrandKey("https://www.google.com"))
    assertEquals(WebBrandKey.FIGMA, resolveWebBrandKey("https://www.figma.com/files"))
    assertEquals(WebBrandKey.DISCORD, resolveWebBrandKey("https://discord.com/app"))
    assertEquals(WebBrandKey.NOTION, resolveWebBrandKey("https://www.notion.so"))

    assertNull(resolveWebBrandKey("https://example.com"))
    assertNull(resolveWebBrandKey("http://localhost:8080"))
    assertNull(resolveWebBrandKey("   "))
  }

  @Test
  fun `resolveProfileSublabel returns email or deterministic local fallback`() {
    val signedIn = ChromeProfile(
      profileDir = "Default",
      name = "Personal",
      userName = "ardinal@gmail.com",
    )
    assertEquals("ardinal@gmail.com", resolveProfileSublabel(signedIn))

    val localOnly = ChromeProfile(
      profileDir = "Default",
      name = "Person 1",
      userName = "",
    )
    assertEquals(LOCAL_CHROME_PROFILE_SUBLABEL, resolveProfileSublabel(localOnly))

    val duplicateEmailLabel = ChromeProfile(
      profileDir = "Profile 2",
      name = "work@corp.com",
      userName = "work@corp.com",
    )
    assertEquals(LOCAL_CHROME_PROFILE_SUBLABEL, resolveProfileSublabel(duplicateEmailLabel))
  }

  @Test
  fun `deriveProfileInitials builds clean 1 to 2 character initials`() {
    assertEquals("P", deriveProfileInitials("Personal"))
    assertEquals("P1", deriveProfileInitials("Person 1"))
    assertEquals("AD", deriveProfileInitials("Ardinal Dev"))
    assertEquals("C", deriveProfileInitials("   "))
  }
}
