package org.telegram.utils.twidget;

import org.telegram.tlgen.TLGen_BotProfileWidget;

/** В сборке без движка виджетов тестовые подмены профиля отключены. */
public final class WidgetProfileDebug {
    private WidgetProfileDebug() {}

    public static TLGen_BotProfileWidget override(long bot) {
        return null;
    }
}
