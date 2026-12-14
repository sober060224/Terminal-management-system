package com.gdou.ferry.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;

/**
 * 仅为 Vite 带内容哈希的构建产物（/assets/**）下发长期不可变缓存头。
 * 根路径、index.html、/api/** 及不存在的 /assets/*（404）不写入该头，
 * 继续沿用 Spring Security 默认的 no-cache, no-store, max-age=0, must-revalidate。
 */
@Configuration
public class StaticAssetCacheConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/**")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
    }
}
