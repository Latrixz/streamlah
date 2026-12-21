package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal actual suspend fun pictureSlice(path: String, top: Int, bottom: Int, most: Int): ByteArray? = withContext(Dispatchers.IO) { PageWordsAndroid.jpeg(path, top, bottom, most) }
