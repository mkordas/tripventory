package io.tripventory.backend

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication(scanBasePackages = ["io.tripventory"])
class TripventoryApplication

fun main(args: Array<String>) {
    runApplication<TripventoryApplication>(*args)
}
