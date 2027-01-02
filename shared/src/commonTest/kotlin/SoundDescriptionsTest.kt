package com.streamlah

import kotlin.test.*

/** Sound descriptions and speakers' names left out of subtitles. On iPhone too, whose regular expressions are its own. */
class SoundDescriptionsTest {
    @Test fun soundsLeftOut() {
        for ((said, left) in listOf(
            "[door slams]" to "", "[dramatic\nmusic]" to "", "JOHN: Get down!" to "Get down!", "- [sighs] Fine.\n- MARY ANN: Good." to "- Fine.\n- Good.",
            "[sighs] JOHN: Well..." to "Well...", "Wait. [gunshot] Run!" to "Wait. Run!", "(DOOR SLAMS)\nWho's there?" to "Who's there?", "Who's there?\n- [knocking]" to "Who's there?", "JOHN:\nGet down!" to "Get down!",
            // Words that are said, or sung, stay.
            "He said: run." to "He said: run.", "It's 10:30." to "It's 10:30.", "AT 10:30 WE GO" to "AT 10:30 WE GO", "(I hope he's wrong)" to "(I hope he's wrong)", "♪ Oh, my love ♪" to "♪ Oh, my love ♪",
            "John: hello" to "John: hello", "I SAID NO!" to "I SAID NO!", "(2024)" to "(2024)", "- Yes.\n- No." to "- Yes.\n- No.", "请坐" to "请坐", "" to "",
        )) assertEquals(left, withoutSounds(said), said)
    }
}
