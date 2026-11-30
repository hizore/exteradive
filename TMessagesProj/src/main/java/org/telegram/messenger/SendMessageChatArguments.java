package org.telegram.messenger;

public class SendMessageChatArguments {
    public static final SendMessageChatArguments EMPTY = new SendMessageChatArguments.Builder().build();

    public final long welcomeMessageChatId;
    public final String quickReplyShortcut;
    public final int quickReplyShortcutId;
    /** UI-thread continuation once the next ordered message can be sent (once per album item). */
    public final Runnable afterOrderedSend;
    public final boolean preserveTextSpacing;

    private SendMessageChatArguments(Builder builder) {
        this.welcomeMessageChatId = builder.welcomeMessageChatId;
        this.quickReplyShortcut = builder.quickReplyShortcut;
        this.quickReplyShortcutId = builder.quickReplyShortcutId;
        this.afterOrderedSend = builder.afterOrderedSend;
        this.preserveTextSpacing = builder.preserveTextSpacing;
    }

    public static class Builder {
        private long welcomeMessageChatId;
        private String quickReplyShortcut;
        private int quickReplyShortcutId;
        private Runnable afterOrderedSend;
        private boolean preserveTextSpacing;

        public void setPreserveTextSpacing(boolean preserveTextSpacing) {
            this.preserveTextSpacing = preserveTextSpacing;
        }

        public void setAfterOrderedSend(Runnable afterOrderedSend) {
            this.afterOrderedSend = afterOrderedSend;
        }

        public void setWelcomeMessageChatId(long welcomeMessageChatId) {
            this.welcomeMessageChatId = welcomeMessageChatId;
        }

        public void setQuickReplyShortcut(String quickReplyShortcut, int quickReplyShortcutId) {
            this.quickReplyShortcut = quickReplyShortcut;
            this.quickReplyShortcutId = quickReplyShortcutId;
        }

        public SendMessageChatArguments build() {
            return new SendMessageChatArguments(this);
        }
    }
}
