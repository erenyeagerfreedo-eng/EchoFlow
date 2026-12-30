package com.echoflow.app

import com.echoflow.app.data.podcast.ApplePodcastSearchParser
import com.echoflow.app.data.podcast.PodcastCategory
import com.echoflow.app.data.podcast.RssPodcastClient
import com.echoflow.app.data.podcast.RssXmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RssParserTest {

    @Test
    fun parsesPodcastItemsWithEnclosures() {
        val xml = """
            <rss version="2.0">
              <channel>
                <title>Test Pod</title>
                <item>
                  <title><![CDATA[Everyday Coffee Chat]]></title>
                  <description><![CDATA[<p>How native speakers order smoothly &amp; naturally.</p>]]></description>
                  <itunes:duration>06:15</itunes:duration>
                  <pubDate>Mon, 29 Dec 2026 08:00:00 GMT</pubDate>
                  <enclosure url="https://example.com/ep1.mp3" type="audio/mpeg" />
                </item>
                <item>
                  <title>Text Only Item</title>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val eps = RssXmlParser.parseEpisodes(xml, "All Ears English")
        assertEquals(1, eps.size)
        assertEquals("Everyday Coffee Chat", eps[0].title)
        assertEquals("https://example.com/ep1.mp3", eps[0].audioUrl)
        assertEquals("06:15", eps[0].durationLabel)
        assertEquals("How native speakers order smoothly & naturally.", eps[0].description)
    }

    @Test
    fun unwrapsTrackingRedirectsForDirectAudio() {
        assertEquals(
            "https://radio-res.cgtn.com/ueditor/audio/test.mp3",
            RssXmlParser.unwrapTrackingRedirect("https://dts.podtrac.com/redirect.mp3/radio-res.cgtn.com/ueditor/audio/test.mp3")
        )
        assertEquals(
            "https://mod.cri.cn/eng/ez/soundstage.mp3",
            RssXmlParser.unwrapTrackingRedirect("http://www.podtrac.com/pts/redirect.mp3/mod.cri.cn/eng/ez/soundstage.mp3")
        )
    }

    @Test
    fun parsesApplePodcastSearchJson() {
        val sample = """
            {
              "resultCount": 2,
              "results": [
                {
                  "collectionId": 12345,
                  "collectionName": "Comedy Show Daily",
                  "artistName": "Jane Doe",
                  "primaryGenreName": "Comedy",
                  "feedUrl": "https://feeds.example.com/comedy.xml",
                  "artworkUrl100": "https://img.example.com/art.jpg"
                },
                {
                  "collectionId": 67890,
                  "collectionName": "Missing Feed Show"
                }
              ]
            }
        """.trimIndent()

        val feeds = ApplePodcastSearchParser.parseResults(sample)
        assertEquals(1, feeds.size)
        assertEquals("Comedy Show Daily", feeds[0].name)
        assertEquals("https://feeds.example.com/comedy.xml", feeds[0].rssUrl)
        assertEquals(PodcastCategory.TALK, feeds[0].category)
    }

    @Test
    fun everyCategoryHasCuratedHttpsFeeds() {
        PodcastCategory.entries.forEach { cat ->
            val list = RssPodcastClient.feedsForCategory(cat)
            assertTrue("Category ${cat.name} should have at least 2 feeds", list.size >= 2)
            assertTrue("Category ${cat.name} should have at least 2 domesticDirect feeds", list.count { it.domesticDirect } >= 2)
            assertTrue("All feeds must use HTTPS", list.all { it.rssUrl.startsWith("https://") })
        }
    }

    @Test
    fun parsesCompleteItemsFromTruncatedRssPrefix() {
        val truncated = """
            <rss version="2.0"><channel>
              <item><title>First Ep</title><enclosure url="https://example.com/1.mp3" /></item>
              <item><title>Second Ep</title><enclosure url="https://example.com/2.mp3" /></item>
              <item><title>Cut off mid-stream</title><description>partial
        """.trimIndent()

        val eps = RssXmlParser.parseEpisodes(truncated, "Test", limit = 10)
        assertEquals(2, eps.size)
        assertEquals("First Ep", eps[0].title)
        assertEquals("Second Ep", eps[1].title)
    }
}
