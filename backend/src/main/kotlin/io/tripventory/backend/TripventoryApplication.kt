package io.tripventory.backend

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.EnableScheduling
import java.time.Clock

@SpringBootApplication(scanBasePackages = ["io.tripventory"])
@EnableScheduling
class TripventoryApplication {
    @Bean
    fun systemClock(): Clock = Clock.systemUTC()
}

fun main(args: Array<String>) {
    startTripventory(args)
}

internal fun startTripventory(args: Array<String>): ConfigurableApplicationContext {
    val context = runApplication<TripventoryApplication>(*args)
    if (context.environment.getProperty("tripventory.pulse.run-once", Boolean::class.java, false)) {
        try {
            val worker = context.getBean(io.tripventory.aviation.pulse.PulseWorker::class.java)
            worker.expire()
            worker.poll()
            context.getBean(io.tripventory.aviation.pulse.PulseDelivery::class.java).drain()
        } finally { context.close() }
        return context
    }
    // The catalogue runners have returned. Scheduled web maintenance must not keep this CLI alive.
    if (context.environment.matchesProfiles("geonames-import") &&
        context.environment.getProperty("spring.main.web-application-type").equals("none", ignoreCase = true)
    ) {
        context.close()
    }
    return context
}
