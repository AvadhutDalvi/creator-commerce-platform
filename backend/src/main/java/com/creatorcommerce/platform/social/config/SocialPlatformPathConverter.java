package com.creatorcommerce.platform.social.config;

import com.creatorcommerce.platform.social.enums.SocialPlatform;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** Accepts the provider path casing used by OAuth redirect URIs. */
@Component
public class SocialPlatformPathConverter implements Converter<String, SocialPlatform> {

    @Override
    public SocialPlatform convert(String source) {
        return SocialPlatform.valueOf(source.toUpperCase(Locale.ROOT));
    }
}
