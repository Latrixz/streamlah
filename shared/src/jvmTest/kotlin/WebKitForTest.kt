package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

/** What the app says to install where a Linux lacks WebKitGTK, by its own /etc/os-release. */
class WebKitForTest {
    @Test fun byDistribution() {
        assertEquals("sudo apt install libwebkit2gtk-4.1-0", webKitFor("NAME=\"Linux Mint\"\nID=linuxmint\nID_LIKE=\"ubuntu debian\""))
        assertEquals("sudo apt install libwebkit2gtk-4.1-0", webKitFor("ID=debian"))
        assertEquals("sudo dnf install webkit2gtk4.1", webKitFor("ID=nobara\nID_LIKE='rhel centos fedora'"))
        assertEquals("sudo pacman -S webkit2gtk-4.1", webKitFor("ID=cachyos\nID_LIKE=arch"))
        assertEquals("sudo zypper install libwebkit2gtk-4_1-0", webKitFor("ID=\"opensuse-tumbleweed\"\nID_LIKE=\"opensuse suse\""))
        assertEquals("WebKitGTK 4.1 (libwebkit2gtk-4.1)", webKitFor(""))
    }
}
