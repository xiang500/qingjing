package com.czit.config;

import com.czit.ai.AiProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfig {
    @Bean(destroyMethod = "shutdown")
    public ExecutorService aiExecutor() {
        return new ThreadPoolExecutor(4, 12, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16),
                task -> daemon(task, "ai-sse"));
    }

    @Bean(destroyMethod = "shutdown")
    public ScheduledExecutorService aiHeartbeat() {
        return Executors.newScheduledThreadPool(2, task -> daemon(task, "ai-heartbeat"));
    }

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }
}
