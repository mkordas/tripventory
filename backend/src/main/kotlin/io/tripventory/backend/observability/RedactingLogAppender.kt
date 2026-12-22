package io.tripventory.backend.observability

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.IThrowableProxy
import ch.qos.logback.core.Appender
import ch.qos.logback.core.AppenderBase
import org.slf4j.LoggerFactory
import org.springframework.boot.context.logging.LoggingApplicationListener
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent
import org.springframework.context.ApplicationListener
import org.springframework.core.Ordered

/**
 * Redacts every log event before any encoder sees it, so the rules are the same for every output format: the pattern
 * console of development, the ECS JSON of production and any other encoder. It covers the message template, the
 * formatted message, the arguments, the MDC values, the key-value pairs and the whole exception chain (message and
 * stack trace text). The event itself is never changed: a copy is passed on.
 */
class RedactingLogAppender(private val delegate: Appender<ILoggingEvent>) : AppenderBase<ILoggingEvent>() {
    init {
        name = delegate.name
        start()
    }

    override fun append(event: ILoggingEvent) {
        delegate.doAppend(RedactingLogEvent(event))
    }

    companion object {
        /**
         * Wraps every appender of every Logback logger that is not wrapped yet. Fails closed: when the logging backend is
         * not Logback, nothing can be redacted, so the application does not start.
         */
        fun installOnAllLoggers() {
            val context = LoggerFactory.getILoggerFactory() as? LoggerContext
                ?: throw IllegalStateException("Logback is required so that log output can be redacted")
            for (logger in context.loggerList) wrapAppenders(logger)
        }

        private fun wrapAppenders(logger: Logger) {
            val appenders = logger.iteratorForAppenders().asSequence().toList()
            for (appender in appenders) {
                if (appender is RedactingLogAppender) continue
                logger.detachAppender(appender)
                logger.addAppender(RedactingLogAppender(appender))
            }
        }
    }
}

/** A copy of a log event whose text is redacted; every other property is the delegate's. */
internal class RedactingLogEvent(private val delegate: ILoggingEvent) : ILoggingEvent by delegate {
    override fun getMessage(): String? = delegate.message?.let(PiiRedactor::redactForLog)

    override fun getFormattedMessage(): String? = delegate.formattedMessage?.let(PiiRedactor::redactForLog)

    override fun getArgumentArray(): Array<Any?>? = delegate.argumentArray?.map { redactArgument(it) }?.toTypedArray()

    override fun getMDCPropertyMap(): Map<String, String> =
        delegate.mdcPropertyMap.mapValues { PiiRedactor.redactForLog(it.value) }

    override fun getKeyValuePairs(): List<org.slf4j.event.KeyValuePair>? =
        delegate.keyValuePairs?.map { pair -> org.slf4j.event.KeyValuePair(pair.key, redactArgument(pair.value)) }

    override fun getThrowableProxy(): IThrowableProxy? = delegate.throwableProxy?.let { RedactingThrowableProxy(it) }

    private fun redactArgument(value: Any?): Any? = if (value is CharSequence) PiiRedactor.redactForLog(value.toString()) else value
}

/** The exception chain with redacted messages; class names and stack frames are code, so they are kept. */
internal class RedactingThrowableProxy(private val delegate: IThrowableProxy) : IThrowableProxy by delegate {
    override fun getMessage(): String? = delegate.message?.let(PiiRedactor::redactForLog)

    override fun getCause(): IThrowableProxy? = delegate.cause?.let { RedactingThrowableProxy(it) }

    override fun getSuppressed(): Array<IThrowableProxy> =
        delegate.suppressed.map { RedactingThrowableProxy(it) }.toTypedArray()
}

/**
 * Wraps the logging appenders once the environment, and with it the Spring Boot logging configuration, is prepared.
 * Registered in META-INF/spring.factories. It runs right after Spring Boot's own logging listener, so application
 * output is never written unwrapped.
 */
class RedactingLogInstaller : ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered {
    override fun onApplicationEvent(event: ApplicationEnvironmentPreparedEvent) {
        RedactingLogAppender.installOnAllLoggers()
    }

    override fun getOrder(): Int = LoggingApplicationListener.DEFAULT_ORDER + 1
}
