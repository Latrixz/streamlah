package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

class LabelTest {
    /** Names a site wrote for its own page (StremioX's subtitles) read as plain words. */
    @Test fun plain() {
        assertEquals("English 5", plainLabel("English &nbsp; <i class=\"fa fa-check\"></i> 5"))
        assertEquals("English HD", plainLabel("English &nbsp; <span class=\"plyr__badge\" title=\"x\">HD</span>"))
        assertEquals("Tom & Jerry 'Live'", plainLabel("Tom &amp; Jerry &#39;Live&#39;"))
        assertEquals("English", plainLabel("  English "))
        assertEquals("<i></i>", plainLabel("<i></i>"))
    }

    /** A story given as HTML (LiveSports'): its line breaks kept as new lines, its tags gone. */
    @Test fun plot() {
        assertEquals("Category: Cricket\nEvent: Test International, Women\nAvailable Servers: 6",
            plainPlot("Category: Cricket<br>Event: Test International, Women<BR />Available Servers: 6"))
        assertEquals("A bold start, Tom & Jerry", plainPlot("A <b>bold</b> start, Tom &amp; Jerry"))
        assertEquals("One\nTwo", plainPlot("<p>One</p><p>Two</p>"))
        assertEquals("Plain\nlines", plainPlot(" Plain \n\n lines "))
    }

    /** A story shown as its HTML shows it: <br> a new line, bold bold; plain text, its own lines kept, untouched. */
    @Test fun story() {
        assertEquals("Category: Cricket\nEvent: Trans-Tasman Trophy\nTime: 11 Dec, 8:20 AM • UTC+6\nAvailable Servers: 10",
            story("Category: Cricket<br>Event: Trans-Tasman Trophy<br>Time: 11 Dec, 8:20 AM • UTC+6<br>Available Servers: 10").text)
        val bold = story("A <b>bold</b> start, Tom &amp; Jerry")
        assertEquals("A bold start, Tom & Jerry", bold.text)
        assertEquals(androidx.compose.ui.text.font.FontWeight.Bold, bold.spanStyles.single().item.fontWeight)
        assertEquals("One\n\nTwo", story("<p>One</p><p>Two</p>").text)
        assertEquals("Plain\n lines", story(" Plain\n lines ").text)
        assertEquals("Lines\n\nkept", story("Lines<br><br>kept<br>").text)
        assertEquals("Cast:\n\n• Ann\n• Bob\n\nOne line, not two", story("Cast:<ul><li>Ann</li><li>Bob</li></ul>One\nline,   not two").text)
        assertEquals("Shown", story("<style>p { color: red }</style><p>Shown</p>").text)
    }
}
