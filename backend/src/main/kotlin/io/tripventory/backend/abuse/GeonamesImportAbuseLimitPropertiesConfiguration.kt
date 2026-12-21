package io.tripventory.backend.abuse

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

/** Import runs without [AbuseLimitConfiguration], but beans such as [AiParseQuotaService] still need the properties type. */
@Configuration
@Profile("geonames-import")
@EnableConfigurationProperties(AbuseLimitProperties::class)
class GeonamesImportAbuseLimitPropertiesConfiguration