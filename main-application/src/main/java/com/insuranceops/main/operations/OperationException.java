package com.insuranceops.main.operations;

class OperationException extends RuntimeException {
    enum Reason {
        INVALID_INPUT, NOT_FOUND, CONFLICT, LEGACY_UNAVAILABLE
    }

    private final Reason reason;

    OperationException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    OperationException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    Reason reason() {
        return reason;
    }
}
