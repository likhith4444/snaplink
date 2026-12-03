package com.likhith.snaplink.service;

/** Domain exceptions, mapped to HTTP problem responses by the GlobalExceptionHandler. */
public final class Exceptions {

    private Exceptions() {
    }

    public static class ShortUrlNotFoundException extends RuntimeException {
        public ShortUrlNotFoundException(String code) {
            super("No short URL found for code '" + code + "'");
        }
    }

    public static class ShortUrlExpiredException extends RuntimeException {
        public ShortUrlExpiredException(String code) {
            super("Short URL '" + code + "' has expired");
        }
    }

    public static class AliasAlreadyExistsException extends RuntimeException {
        public AliasAlreadyExistsException(String alias) {
            super("The alias '" + alias + "' is already taken");
        }
    }

    public static class InvalidUrlException extends RuntimeException {
        public InvalidUrlException(String message) {
            super(message);
        }
    }
}
