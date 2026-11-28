package com.example.ordermanagement.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;

/** Freeze MDC while the event is emitted, before request cleanup or transaction callbacks return. */
public final class CapturedLogs implements AutoCloseable {
    private final Logger logger;
    private final Level previous;
    private final CountDownLatch firstEvent = new CountDownLatch(1);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>() {
        @Override protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            super.append(event);
            firstEvent.countDown();
        }
    };

    public CapturedLogs(Class<?> type) {
        logger = (Logger) LoggerFactory.getLogger(type);
        previous = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender.list = new CopyOnWriteArrayList<>();
        appender.start();
        logger.addAppender(appender);
    }

    public List<ILoggingEvent> events() { return List.copyOf(appender.list); }
    public List<String> messages() { return events().stream().map(ILoggingEvent::getFormattedMessage).toList(); }
    public boolean awaitFirstEvent(Duration timeout) throws InterruptedException {
        return firstEvent.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }
    public void clear() { appender.list.clear(); }

    @Override public void close() {
        logger.detachAppender(appender);
        logger.setLevel(previous);
        appender.stop();
    }
}
