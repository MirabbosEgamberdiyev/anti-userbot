package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Enables safe conditional caching for immutable-style static Web Admin Panel assets ({@code
 * /admin/*.js}, {@code /admin/*.css}, {@code /admin/*.svg}) while leaving all {@code /api/**}
 * responses strictly {@code no-store} under Spring Security.
 */
@Configuration
public class AdminWebResourceConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/admin/*.js", "/admin/*.css", "/admin/*.svg")
                .addResourceLocations("classpath:/static/admin/")
                .setCacheControl(
                        CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic().mustRevalidate());
    }
}
