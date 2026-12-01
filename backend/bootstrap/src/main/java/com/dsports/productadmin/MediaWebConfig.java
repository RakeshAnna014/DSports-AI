package com.dsports.productadmin;

import com.dsports.catalog.media.ImageProcessor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.http.codec.multipart.DefaultPartHttpMessageReader;
import org.springframework.http.codec.multipart.MultipartHttpMessageReader;
import org.springframework.web.reactive.config.WebFluxConfigurer;

/** Caps what an upload may use before the controller sees it: at most 3 parts, each no larger than a photo plus a little. */
@Configuration
public class MediaWebConfig implements WebFluxConfigurer {

    @Override
    public void configureHttpMessageCodecs(ServerCodecConfigurer configurer) {
        var reader = new DefaultPartHttpMessageReader();
        reader.setMaxParts(3);
        reader.setMaxInMemorySize(512 * 1024);
        reader.setMaxDiskUsagePerPart(ImageProcessor.MAX_BYTES + 64L * 1024);
        reader.setMaxHeadersSize(16 * 1024);
        configurer.defaultCodecs().multipartReader(new MultipartHttpMessageReader(reader));
    }
}
