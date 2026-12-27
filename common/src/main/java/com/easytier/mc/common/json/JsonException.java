package com.easytier.mc.common.json;

/** Thrown when a JSON document is malformed. */
public class JsonException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public JsonException(String message) {
        super(message);
    }
}
