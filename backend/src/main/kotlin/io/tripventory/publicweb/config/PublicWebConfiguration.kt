package io.tripventory.publicweb.config

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(PublicWebProperties::class)
class PublicWebConfiguration
