package dev.wonderdesk.launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * The Launcher as the phone's digital assistant. Holding the power button opens the floating button's menu without starting a screen:
 * [AssistEntryActivity] did, even if nobody saw it, and a call or video in another app took that for leaving and shrank to a small window.
 */
class AssistantService : VoiceInteractionService()

class AssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistantSession(this)
}

private class AssistantSession(c: Context) : VoiceInteractionSession(c) {
    // No window of its own: the menu belongs to the floating button.
    override fun onPrepareShow(args: Bundle?, showFlags: Int) { super.onPrepareShow(args, showFlags); setUiEnabled(false) }
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val button = LockService.instance
        if (button != null && AssistActions.enabled(context)) button.openAssistMenu()
        else context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        hide()
    }
}

/**
 * Android wants an assistant to name a speech recogniser; without one it leaves the phone with no assistant at all. This one says it can't
 * listen, and the manifest doesn't offer it to anyone: dictation everywhere else goes on with the phone's own.
 */
class NoSpeechService : RecognitionService() {
    override fun onStartListening(i: Intent?, back: Callback?) { runCatching { back?.error(SpeechRecognizer.ERROR_CLIENT) } }
    override fun onCancel(back: Callback?) {}
    override fun onStopListening(back: Callback?) {}
}
