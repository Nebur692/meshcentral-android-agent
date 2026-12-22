package com.meshcentral.agent

import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.ContextThemeWrapper
import android.view.WindowManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A message from the server, or a question for the person holding the device. The accessibility service draws it, over
 * any app and the lock screen, since some makers do not let apps open a window from the background; without the service, an
 * activity does. A question nobody answers is a no.
 *
 * Un mensaje del servidor, o una pregunta a quien tiene el aparato. Lo dibuja el servicio de accesibilidad, sobre
 * cualquier app y sobre el bloqueo, porque algunos fabricantes no dejan abrir ventanas en segundo plano; sin el servicio, una
 * actividad. Una pregunta sin contestar es un no.
 */
class Question private constructor(private val title: String, private val text: String, private val onAnswer: ((Boolean) -> Unit)?) {
    private val id = next.incrementAndGet()
    private val main = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var done = false

    fun show(context: Context, windowType: Int?, onClosed: () -> Unit) {
        val builder = MaterialAlertDialogBuilder(context).setTitle(title).setMessage(text)
        if (onAnswer == null) builder.setPositiveButton(android.R.string.ok, null)
        else builder.setPositiveButton(R.string.allow) { _, _ -> answer(true) }.setNegativeButton(R.string.deny) { _, _ -> answer(false) }
        dialog = builder.create().apply {
            windowType?.let { window?.setType(it) }
            setCanceledOnTouchOutside(false)
            setOnDismissListener { answer(false); onClosed() }
            show()
        }
    }

    fun answer(allowed: Boolean) {
        main.post {
            if (done) return@post
            done = true
            all.remove(id)
            main.removeCallbacksAndMessages(null)
            onAnswer?.invoke(allowed)
            runCatching { dialog?.dismiss() }
        }
    }

    private fun open(context: Context) = main.post {
        all[id] = this
        if (onAnswer != null) main.postDelayed({ answer(false) }, TIMEOUT_MS)
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "MeshAgent:question").acquire(5_000)
        val service = MeshInputAccessibilityService.instance
        if (service != null) {
            service.asking = onAnswer != null
            val shown = runCatching {
                show(ContextThemeWrapper(service, R.style.Theme_MeshCentralAgent), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) { service.asking = false }
            }.isSuccess
            if (shown) return@post
            service.asking = false
        }
        context.startActivity(Intent(context, QuestionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
            .putExtra(ID, id))
    }

    companion object {
        const val ID = "id"
        private const val TIMEOUT_MS = 30_000L
        private val all = ConcurrentHashMap<Int, Question>()
        private val next = AtomicInteger()

        fun waiting(id: Int): Question? = all[id]
        fun ask(context: Context, title: String, text: String, onAnswer: (Boolean) -> Unit) { Question(title, text, onAnswer).open(context) }
        fun tell(context: Context, title: String, text: String) { Question(title, text, null).open(context) }
    }
}
