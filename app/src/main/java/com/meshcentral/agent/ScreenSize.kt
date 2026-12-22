package com.meshcentral.agent

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display

/** The whole screen as it is held now, bars and notch included. / La pantalla entera según se sujeta, con barras y muesca. */
fun screenSize(context: Context): Point = Point().also { size ->
    @Suppress("DEPRECATION") // Its replacement needs a window, and services have none. / Su sustituto pide una ventana.
    (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(size)
}

/** From the image the remote side sees, maybe scaled, to the screen. / De la imagen remota, quizá reducida, a la pantalla. */
fun fromRemote(value: Int): Int = if (g_desktop_scalingLevel == 1024) value else (value * 1024) / g_desktop_scalingLevel
