package com.meshcentral.agent

import okhttp3.OkHttpClient
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** One set of threads for every socket. / Un solo juego de hilos para todos los sockets. */
internal object Http { val base by lazy { OkHttpClient() } }

/** Why a connection could not be opened. / Por qué no se ha podido abrir una conexión. */
internal fun connectionFaultOf(error: Throwable, status: Int?): String = when {
    status != null -> "conexion/iniciar-sesion/error-remoto"
    error is UnknownHostException -> "conexion/iniciar-sesion/dns"
    error is SocketTimeoutException -> "conexion/iniciar-sesion/tiempo-agotado"
    error is SSLException -> "conexion/iniciar-sesion/tls"
    (error is ConnectException) || (error is NoRouteToHostException) -> "conexion/iniciar-sesion/sin-conexion"
    else -> "conexion/iniciar-sesion/conexion-cortada"
}

/** What a person reads about it. / Lo que lee una persona. */
internal fun connectionFaultText(key: String): Int = when (key) {
    "conexion/iniciar-sesion/dns" -> R.string.fault_dns
    "conexion/iniciar-sesion/tiempo-agotado" -> R.string.fault_timeout
    "conexion/iniciar-sesion/tls" -> R.string.fault_tls
    "conexion/iniciar-sesion/sin-conexion" -> R.string.fault_unreachable
    "conexion/iniciar-sesion/conexion-cortada" -> R.string.fault_cut
    "conexion/iniciar-sesion/error-remoto" -> R.string.fault_answer
    "conexion/iniciar-sesion/rechazo-remoto" -> R.string.fault_refused
    "conexion/iniciar-sesion/respuesta-ilegible" -> R.string.fault_unreadable
    "conexion/verificar-identidad/credencial-invalida" -> R.string.fault_other_server
    else -> R.string.fault_identity
}
