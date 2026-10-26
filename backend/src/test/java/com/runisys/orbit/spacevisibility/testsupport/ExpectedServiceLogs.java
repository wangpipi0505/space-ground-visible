package com.runisys.orbit.spacevisibility.testsupport;

import static org.assertj.core.api.Assertions.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

/** 局部捕获预期故障日志，退出先恢复原logger，再断言数量及内容，不吞未知服务错误。 */
public final class ExpectedServiceLogs implements AutoCloseable {
    private final Logger logger;
    private final boolean additive;
    private final ListAppender<ILoggingEvent> capture = new ListAppender<>();
    private final String message;
    private final int count;

    public ExpectedServiceLogs(Class<?> type, String message, int count) {
        logger = (Logger) LoggerFactory.getLogger(type);
        this.message = message;
        this.count = count;
        additive = logger.isAdditive();
        capture.start();
        logger.addAppender(capture);
        logger.setAdditive(false);
    }

    public void close() {
        logger.detachAppender(capture);
        logger.setAdditive(additive);
        capture.stop();
        java.util.List<String> warnings = new java.util.ArrayList<>();
        for (ILoggingEvent event : capture.list)
            if (event.getLevel().isGreaterOrEqual(Level.WARN))
                warnings.add(event.getFormattedMessage());
        assertThat(warnings).hasSize(count);
        warnings.forEach(text -> assertThat(text).contains(message));
    }
}
