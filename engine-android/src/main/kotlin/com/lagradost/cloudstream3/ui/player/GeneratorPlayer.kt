package com.lagradost.cloudstream3.ui.player

import androidx.fragment.app.Fragment

/**
 * CloudStream's player screen, by name only: StreamLah plays with a player of its own, so no fragment is ever one.
 * Extensions that change CloudStream's player look for it in every fragment the app shows (StreamBoost's PlayerHook:
 * `f is GeneratorPlayer`, in its fragment callbacks). Without this class that check failed with NoClassDefFoundError
 * inside the fragment manager, and the fragment being shown was dropped: StreamPlay's settings ("StreamPlay showed
 * no settings", Discord) and any other extension's dialog, while StreamBoost was installed.
 */
abstract class GeneratorPlayer : Fragment()
