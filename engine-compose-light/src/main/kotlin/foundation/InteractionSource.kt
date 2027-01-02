package androidx.compose.foundation.interaction

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

interface Interaction
interface InteractionSource { val interactions: Flow<Interaction> }
interface MutableInteractionSource : InteractionSource
/** One that never says anything: presses and focus are the app's. */
private class Silent : MutableInteractionSource { override val interactions: Flow<Interaction> = MutableSharedFlow() }
fun MutableInteractionSource(): MutableInteractionSource = Silent()
