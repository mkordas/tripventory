package io.tripventory.connect.domain

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(ConnectProperties::class)
class ConnectConfiguration
