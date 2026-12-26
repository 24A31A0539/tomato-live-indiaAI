package com.tomatolive.support.service.provider;

/**
 * Raised on recoverable upstream LLM failures (timeout, 429, 5xx, invalid response,
 * runtime 401/403, tool-loop limit) so SupportChatService can switch to FALLBACK_LOCAL.
 */
public class SupportProviderException extends RuntimeException {

    private final String code;

    public SupportProviderException(String code, String message) {
        super(message);
        this.code = code;
    }

    public SupportProviderException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
