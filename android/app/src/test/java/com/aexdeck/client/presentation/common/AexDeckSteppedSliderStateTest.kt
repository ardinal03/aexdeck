package com.aexdeck.client.presentation.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AexDeckSteppedSliderStateTest {

  @Test
  fun dragHoldsPositionAgainstStaleAndIntermediateRemoteEchoesUntilConfirmed() {
    val state = AexDeckSteppedSliderState(
      initialValue = 25,
      minVal = 0,
      maxVal = 100,
      step = 1,
    )
    val emitted = mutableListOf<Int>()
    var finishedVal: Int? = null

    state.onDragStateChanged(true)
    assertTrue(state.isDragging)

    state.onRawValueChange(52.4f) { emitted += it }
    state.onRawValueChange(74.6f) { emitted += it }
    assertEquals(listOf(52, 75), emitted)
    assertEquals(75, state.displayValue)

    // Remote echo during active drag must be ignored.
    state.syncRemote(25)
    assertEquals(75, state.displayValue)

    // Release snaps to final stepped value and keeps pendingCommit locked.
    state.onRawValueChangeFinished(
      raw = 74.6f,
      onStepChange = { emitted += it },
      onStepFinished = { finishedVal = it },
    )
    assertFalse(state.isDragging)
    assertEquals(75, finishedVal)
    assertEquals(75, state.pendingCommit)
    assertEquals(75f, state.position, 0.001f)

    // Pre-drag value (25) or intermediate value (52) arriving right after release must NOT bounce back.
    state.syncRemote(25)
    assertEquals(75, state.displayValue)
    state.syncRemote(52)
    assertEquals(75, state.displayValue)

    // Matching host confirmation clears pendingCommit cleanly.
    state.syncRemote(75)
    assertNull(state.pendingCommit)
    assertEquals(75, state.displayValue)

    // Subsequent external host change syncs normally.
    state.syncRemote(40)
    assertEquals(40, state.displayValue)
  }

  @Test
  fun timeoutReconcilesToLatestRemoteWhenHostClampsOrDropsUpdate() {
    val state = AexDeckSteppedSliderState(
      initialValue = 30,
      minVal = 0,
      maxVal = 100,
      step = 1,
    )

    state.onDragStateChanged(true)
    state.onRawValueChange(80f) {}
    state.onRawValueChangeFinished(80f, onStepChange = {}, onStepFinished = {})
    assertEquals(80, state.pendingCommit)

    // Host clamped to 78 instead of 80; while waiting, slider stays at 80.
    state.syncRemote(78)
    assertEquals(80, state.displayValue)

    // Confirmation timeout expires -> reconciles cleanly to 78.
    state.expirePending(expectedPending = 80, remoteValue = 78)
    assertNull(state.pendingCommit)
    assertEquals(78, state.displayValue)
  }

  @Test
  fun steppedNightLightRoundsTo50KAndTapCommitsImmediately() {
    val state = AexDeckSteppedSliderState(
      initialValue = 4000,
      minVal = 1700,
      maxVal = 6500,
      step = 50,
    )
    val emitted = mutableListOf<Int>()
    var finished: Int? = null

    // Tap (no prior onDragStateChanged(true)):
    state.onRawValueChange(3230f) { emitted += it }
    state.onRawValueChangeFinished(
      raw = 3230f,
      onStepChange = { emitted += it },
      onStepFinished = { finished = it },
    )

    assertEquals(listOf(3250), emitted)
    assertEquals(3250, finished)
    assertEquals(3250, state.displayValue)
    assertEquals(3250f, state.position, 0.001f)
  }
}
