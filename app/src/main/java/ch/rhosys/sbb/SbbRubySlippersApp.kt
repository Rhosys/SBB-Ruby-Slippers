package ch.rhosys.sbb

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import ch.rhosys.sbb.data.local.location.LocationProvider
import ch.rhosys.sbb.domain.RouteRepository
import ch.rhosys.sbb.notification.JourneyNotificationService
import ch.rhosys.sbb.ui.widget.JourneyWidgetSyncer
import ch.rhosys.sbb.wear.PhoneWearDataPusher
import ch.rhosys.sbb.worker.GtfsImportWorker
import ch.rhosys.sbb.worker.LiveDelayRefreshWorker
import ch.rhosys.sbb.worker.RouteNotificationScheduler
import ch.rhosys.sbb.worker.RouteNotificationWorker
import com.posthog.PostHog
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class SbbRubySlippersApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var journeyWidgetSyncer: JourneyWidgetSyncer
    @Inject lateinit var notificationScheduler: RouteNotificationScheduler
    @Inject lateinit var routeRepository: RouteRepository
    @Inject lateinit var phoneWearDataPusher: PhoneWearDataPusher
    @Inject lateinit var locationProvider: LocationProvider

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var startupError: Throwable? = null
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        journeyWidgetSyncer.start()
        phoneWearDataPusher.start()
        // Track location for the whole app lifetime, not just while a screen asks for it —
        // a no-op if permission isn't granted yet; retried once it is (see HomeScreen).
        locationProvider.start()
        GtfsImportWorker.schedule(this)
        LiveDelayRefreshWorker.schedule(this)
        createNotificationChannel()
        applicationScope.launch {
            notificationScheduler.schedule(routeRepository.getRecurringRoutes().first())
        }
        installCrashHandler()

        try {
            initPostHog()
        } catch (e: Throwable) {
            Log.e("SbbRubySlippersApp", "PostHog init failed", e)
            startupError = e
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            RouteNotificationWorker.CHANNEL_ID,
            "Departure reminders",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Notifies you before recurring route departures"
        }
        manager.createNotificationChannel(channel)

        val journeyChannel = NotificationChannel(
            JourneyNotificationService.CHANNEL_ID,
            "Active journey",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Ongoing progress for the journey you're currently on"
            setShowBadge(false)
        }
        manager.createNotificationChannel(journeyChannel)
    }

    private fun initPostHog() {
        val config = PostHogAndroidConfig(
            apiKey = "phc_D195RxeDm7isiEPFR31SxBu0KED0Bdc0z9nwSlWM58",
            host = "https://live.rhosys.ch",
        ).apply {
            captureApplicationLifecycleEvents = true
            captureDeepLinks = true
            sessionReplay = true
        }
        PostHogAndroid.setup(this, config)
    }

    private fun installCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                PostHog.capture(
                    event = "app_crashed",
                    properties = mapOf(
                        "exception" to throwable.javaClass.name,
                        "message" to (throwable.message ?: ""),
                        "stacktrace" to throwable.stackTraceToString(),
                    ),
                )
                PostHog.flush()
            } catch (_: Throwable) {}
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}
