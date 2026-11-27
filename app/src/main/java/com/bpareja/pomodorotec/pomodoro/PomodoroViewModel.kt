package com.bpareja.pomodorotec.pomodoro

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.RingtoneManager
import android.os.CountDownTimer
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.bpareja.pomodorotec.MainActivity
import com.bpareja.pomodorotec.PomodoroReceiver
import com.bpareja.pomodorotec.R
import com.bpareja.pomodorotec.utils.DataSyncManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName

enum class Phase {
    FOCUS, BREAK
}
class PomodoroViewModel(application: Application) : AndroidViewModel(application) {
    init {
        instance = this
    }
    // Singleton para acceder al ViewModel desde el BroadcastReceiver
    companion object {
        internal var instance: PomodoroViewModel? = null
        fun skipBreak() {
            instance?.startFocusSession()  // Saltar el descanso y comenzar sesión de concentración
        }
    }

    private val context = getApplication<Application>().applicationContext

    // Estados observables (LiveData)
    private val _timeLeft = MutableLiveData("00:30") // Tiempo mostrado en UI
    val timeLeft: LiveData<String> = _timeLeft

    private val _isRunning = MutableLiveData(false) // Estado del timer
    val isRunning: LiveData<Boolean> = _isRunning

    private val _currentPhase = MutableLiveData(Phase.FOCUS)// Fase actual
    val currentPhase: LiveData<Phase> = _currentPhase

    private val _isSkipBreakButtonVisible = MutableLiveData(false)// Visibilidad botón saltar
    val isSkipBreakButtonVisible: LiveData<Boolean> = _isSkipBreakButtonVisible

    private val _progress = MutableLiveData(0f) // Progreso (0-1)
    val progress: LiveData<Float> = _progress

    // Variables de control del timer
    private var countDownTimer: CountDownTimer? = null

    private var totalTimeInMillis: Long = 30 * 1000L // Tiempo total (30 seg para pruebas)
    private var timeRemainingInMillis: Long = 30 * 1000L // Tiempo inicial para FOCUS

    // ----------- FUNCIONES PRINCIPALES ------------

    fun startFocusSession() {
        countDownTimer?.cancel()
        _currentPhase.value = Phase.FOCUS
        timeRemainingInMillis = 30 * 1000L
        totalTimeInMillis = timeRemainingInMillis
        _timeLeft.value = "00:30"
        _progress.value = 0f
        _isSkipBreakButtonVisible.value = false
        startTimer()
    }

    private fun startBreakSession() {
        _currentPhase.value = Phase.BREAK
        timeRemainingInMillis = 10 * 1000L
        totalTimeInMillis = timeRemainingInMillis
        _timeLeft.value = "00:10"
        _progress.value = 0f
        _isSkipBreakButtonVisible.value = true
        startTimer()
    }

    fun startTimer() {
        countDownTimer?.cancel()
        _isRunning.value = true
        showNotification()

        countDownTimer = object : CountDownTimer(timeRemainingInMillis, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                timeRemainingInMillis = millisUntilFinished
                val minutes = (millisUntilFinished / 1000) / 60
                val seconds = (millisUntilFinished / 1000) % 60
                _timeLeft.value = String.format("%02d:%02d", minutes, seconds)
                val progress = 1f - (millisUntilFinished.toFloat() / totalTimeInMillis.toFloat())
                _progress.value = progress

                // ----------- GUARDAR DATOS Y ACTUALIZAR NOTIFICACIÓN EN VIVO -------------
                updateWidgetData()
                showNotification()
            }
            override fun onFinish() {
                _isRunning.value = false
                _progress.value = 1f
                when (_currentPhase.value) {
                    Phase.FOCUS -> startBreakSession()
                    Phase.BREAK -> startFocusSession()
                    null -> {}
                }
            }
        }.start()
    }

    fun updateDurations(sessionDuration: Int, breakDuration: Int) {
        DataSyncManager.sendPomodoroData(
            context = getApplication(),
            sessionDuration = sessionDuration,
            breakDuration = breakDuration
        )
    }

    fun updateTimerData() {
        DataSyncManager.sendPomodoroData(
            context = getApplication(),
            sessionDuration = 25,
            breakDuration = 5
        )
    }

    fun pauseTimer() {
        countDownTimer?.cancel()
        _isRunning.value = false
        updateWidgetData()
        showNotification()
    }

    fun resetTimer() {
        countDownTimer?.cancel()
        _isRunning.value = false
        _currentPhase.value = Phase.FOCUS
        timeRemainingInMillis = 30 * 1000L
        totalTimeInMillis = timeRemainingInMillis
        _timeLeft.value = "00:30"
        _progress.value = 0f
        _isSkipBreakButtonVisible.value = false
        updateWidgetData()
        cancelNotification()
    }

    // -------------- ACTUALIZACIÓN DE WIDGET -----------------

    private fun updateWidgetData() {
        // Guarda datos en SharedPreferences
        val prefs = context.getSharedPreferences("pomodoro_prefs", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString("phase", _currentPhase.value?.let { if (it == Phase.FOCUS) "Concentración" else "Descanso" } ?: "Concentración")
            putString("timeLeft", _timeLeft.value ?: "00:30")
            putInt("progress", ((1f - (timeRemainingInMillis.toFloat() / totalTimeInMillis.toFloat())) * 100).toInt())
            apply()
        }
        // Fuerza actualización de widget
        val intent = Intent(context, com.bpareja.pomodorotec.PomodoroWidgetProvider::class.java)
        intent.action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
        val ids = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, com.bpareja.pomodorotec.PomodoroWidgetProvider::class.java))
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
        context.sendBroadcast(intent)
    }

    fun cancelNotification() {
        with(NotificationManagerCompat.from(context)) {
            cancel(MainActivity.NOTIFICATION_ID)
        }
    }

    // ----------------- NOTIFICACIÓN AVANZADA Y DINÁMICA ------------------------

    fun showNotification(titleOverride: String? = null, messageOverride: String? = null) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val isRunningState = _isRunning.value == true
        val currentPhaseState = _currentPhase.value ?: Phase.FOCUS
        val formattedTime = _timeLeft.value?.let { if (it != "00:00") it else "Finalizado" } ?: "00:30"

        val customTitle = titleOverride ?: when {
            !isRunningState && currentPhaseState == Phase.FOCUS -> "⏸️ Concentración Pausada ($formattedTime)"
            !isRunningState && currentPhaseState == Phase.BREAK -> "⏸️ Descanso Pausado ($formattedTime)"
            currentPhaseState == Phase.FOCUS -> "🎯 Concentración Activa ($formattedTime)"
            currentPhaseState == Phase.BREAK -> "☕ Tiempo de Descanso ($formattedTime)"
            else -> "PomodoroTec"
        }

        val customMessage = messageOverride ?: when {
            !isRunningState -> "⏱️ Temporizador en pausa. Presiona Reanudar para continuar."
            currentPhaseState == Phase.FOCUS -> "💪 Restan $formattedTime. ¡Mantén el enfoque!"
            currentPhaseState == Phase.BREAK -> "🧘‍♂️ Restan $formattedTime. ¡Relájate un momento!"
            else -> "Temporizador en ejecución"
        }

        val subText = when (currentPhaseState) {
            Phase.FOCUS -> if (isRunningState) "Fase: Concentración" else "Estado: Pausado"
            Phase.BREAK -> if (isRunningState) "Fase: Descanso" else "Estado: Pausado"
        }

        val bigImage = BitmapFactory.decodeResource(
            context.resources,
            if (currentPhaseState == Phase.FOCUS) R.drawable.focus_image
            else R.drawable.break_image
        )
        val style = NotificationCompat.BigPictureStyle().bigPicture(bigImage)

        val notificationColor = when {
            !isRunningState -> Color.rgb(217, 119, 6)
            currentPhaseState == Phase.FOCUS -> Color.rgb(178, 34, 34)
            else -> Color.rgb(46, 139, 87)
        }

        val vibrationPattern = if (currentPhaseState == Phase.FOCUS)
            longArrayOf(0, 100, 100, 100)
        else
            longArrayOf(0, 500, 500)

        // Intents para acciones de transmisión
        val pauseIntent = Intent(context, PomodoroReceiver::class.java).apply { action = "PAUSE_TIMER" }
        val pausePendingIntent = PendingIntent.getBroadcast(
            context, 1, pauseIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val resumeIntent = Intent(context, PomodoroReceiver::class.java).apply { action = "RESUME_TIMER" }
        val resumePendingIntent = PendingIntent.getBroadcast(
            context, 2, resumeIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val skipIntent = Intent(context, PomodoroReceiver::class.java).apply { action = "SKIP_BREAK" }
        val skipPendingIntent = PendingIntent.getBroadcast(
            context, 3, skipIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val endIntent = Intent(context, PomodoroReceiver::class.java).apply { action = "END_TIMER" }
        val endPendingIntent = PendingIntent.getBroadcast(
            context, 4, endIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val progress = if (totalTimeInMillis > 0) {
            (((totalTimeInMillis - timeRemainingInMillis) * 100) / totalTimeInMillis).toInt()
        } else 0

        val builder = NotificationCompat.Builder(context, MainActivity.CHANNEL_ID)
            .setSmallIcon(
                if (currentPhaseState == Phase.FOCUS) R.drawable.baseline_center_focus_strong_24
                else R.drawable.baseline_free_breakfast_24
            )
            .setContentTitle(customTitle)
            .setContentText(customMessage)
            .setSubText(subText)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(pendingIntent)
            .setOngoing(isRunningState)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setColor(notificationColor)
            .setColorized(true)
            .setLights(notificationColor, 1000, 1000)
            .setVibrate(vibrationPattern)
            .setProgress(100, progress, false)
            .setSound(
                RingtoneManager.getDefaultUri(
                    if (currentPhaseState == Phase.FOCUS) RingtoneManager.TYPE_NOTIFICATION
                    else RingtoneManager.TYPE_NOTIFICATION
                )
            )

        if (isRunningState) {
            builder.addAction(R.drawable.baseline_pause_circle_24, "Pausar", pausePendingIntent)
        } else {
            builder.addAction(R.drawable.ic_resume, "Reanudar", resumePendingIntent)
        }

        if (currentPhaseState == Phase.BREAK) {
            builder.addAction(R.drawable.ic_skip, "Saltar", skipPendingIntent)
        }

        builder.addAction(R.drawable.ic_stop, "Terminar", endPendingIntent)

        with(NotificationManagerCompat.from(context)) {
            if (ActivityCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                notify(MainActivity.NOTIFICATION_ID, builder.build())
            }
        }
    }
}
