package com.runisys.orbit.spacevisibility.application.space.catalog;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 默认关闭；绑定属性不产生目录或线程。线程数和队列容量必须为正数，存储根须由启用方指定。 */
@ConfigurationProperties(prefix = "space.catalog.import")
public class CatalogImportProperties {
    private boolean enabled;
    private String storageRoot;
    private int workerThreads = 1, queueCapacity = 4;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getStorageRoot() {
        return storageRoot;
    }

    public void setStorageRoot(String root) {
        this.storageRoot = root;
    }

    public int getWorkerThreads() {
        return workerThreads;
    }

    public void setWorkerThreads(int count) {
        if (count <= 0) throw new IllegalArgumentException("工作线程数必须为正数");
        workerThreads = count;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public void setQueueCapacity(int count) {
        if (count <= 0) throw new IllegalArgumentException("队列容量必须为正数");
        queueCapacity = count;
    }
}
