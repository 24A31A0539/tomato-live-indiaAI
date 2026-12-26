package com.tomatolive.support.service.provider;

public record SupportLlmResult(
        String answer,
        String providerName,
        boolean grounded
) {
}
