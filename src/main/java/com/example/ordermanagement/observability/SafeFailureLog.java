package com.example.ordermanagement.observability;

/** Exception messages/causes may contain SQL values, credentials or user input. */
public final class SafeFailureLog {
    private SafeFailureLog() { }

    public static String location(Throwable failure) {
        for (StackTraceElement frame : failure.getStackTrace()) {
            if (frame.getClassName().startsWith("com.example.ordermanagement.")) {
                return frame.toString();
            }
        }
        return "unavailable";
    }
}
