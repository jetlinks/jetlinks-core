package org.jetlinks.core.utils;

final class SerializationTestSupport {
    private SerializationTestSupport() { }

    interface Action { void run() throws Exception; }

    static <T extends Throwable> T assertThrows(Class<T> type, Action action) {
        return assertThrows("", type, action);
    }

    static <T extends Throwable> T assertThrows(String message, Class<T> type, Action action) {
        try {
            action.run();
        } catch (Throwable error) {
            if (type.isInstance(error)) return type.cast(error);
            throw new AssertionError(message + " expected " + type.getName(), error);
        }
        throw new AssertionError(message + " expected " + type.getName());
    }
}
