package org.databasebrowser.ui.common;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import org.databasebrowser.core.domain.error.CoreException;

/** Текст ошибки для UI: основное сообщение и цепочка причин без стека и без повторов. */
public final class ErrorText {
    private static final String FALLBACK = "Не удалось выполнить операцию";

    private ErrorText() {}

    public static String mainMessage(Throwable failure) {
        if (failure instanceof CoreException && usable(failure.getMessage())) {
            return failure.getMessage();
        }
        return FALLBACK;
    }

    public static String text(Throwable failure) {
        String main = mainMessage(failure);
        StringBuilder text = new StringBuilder(main);
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<String> seen = new LinkedHashSet<>();
        seen.add(main);
        visited.add(failure);
        Throwable cause = failure.getCause();
        while (cause != null && visited.add(cause)) {
            String message = usable(cause.getMessage()) ? cause.getMessage() : cause.getClass().getSimpleName();
            if (seen.add(message)) {
                text.append('\n').append("Причина: ").append(message);
            }
            cause = cause.getCause();
        }
        return text.toString();
    }

    private static boolean usable(String message) {
        return message != null && !message.isBlank();
    }
}
