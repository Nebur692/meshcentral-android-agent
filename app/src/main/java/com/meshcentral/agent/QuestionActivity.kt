package com.meshcentral.agent

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity

/** Shows a [Question] when the accessibility service is off. / Enseña una [Question] si el servicio de accesibilidad está apagado. */
class QuestionActivity : AppCompatActivity() {
    private var question: Question? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val asked = Question.waiting(intent.getIntExtra(Question.ID, 0))
        if (asked == null) { finish(); return }
        question = asked
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        asked.show(this, null) { finish() }
    }

    override fun onDestroy() {
        if (isFinishing) question?.answer(false)
        super.onDestroy()
    }
}
