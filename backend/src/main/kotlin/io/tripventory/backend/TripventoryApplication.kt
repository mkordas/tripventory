package io.tripventory.backend

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Bean
import java.time.Clock

@SpringBootApplication(scanBasePackages = ["io.tripventory"])
class TripventoryApplication {
    @Bean
    fun systemClock(): Clock = Clock.systemUTC()
}

fun main(args: Array<String>) {
    runApplication<TripventoryApplication>(*args)
}
