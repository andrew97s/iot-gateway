package com.zhian.gateway.framework.log;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.Layout;

/**
 * 把已经输出到日志文件的同一条文本推进实时日志。
 * 这个类由 logback 在启动时加载，里面不能再打日志，否则会递归。
 */
public class LogStreamAppender extends AppenderBase<ILoggingEvent>
{
    private String pattern = "%d{HH:mm:ss.SSS} [%thread] %-5level %logger{20} - %msg%n";

    private Layout<ILoggingEvent> layout;

    public void setPattern(String pattern)
    {
        this.pattern = pattern;
    }

    @Override
    public void start()
    {
        PatternLayout patternLayout = new PatternLayout();
        patternLayout.setContext(getContext());
        patternLayout.setPattern(pattern);
        patternLayout.start();
        this.layout = patternLayout;
        super.start();
    }

    @Override
    protected void append(ILoggingEvent event)
    {
        if (!isStarted() || layout == null || event == null)
        {
            return;
        }
        try
        {
            LogStreamHub.publish(layout.doLayout(event));
        }
        catch (Exception ignored)
        {
        }
    }
}
