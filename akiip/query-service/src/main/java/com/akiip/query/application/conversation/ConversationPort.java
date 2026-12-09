package com.akiip.query.application.conversation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** PORT: conversations, messages and feedback (tables of migration V6). Everything is scoped to a tenant. */
public interface ConversationPort {

    void create(Conversation conversation);

    Optional<Conversation> find(UUID tenantId, UUID conversationId);

    /** The user's conversations, most recently used first. */
    List<Conversation> list(UUID tenantId, String userSubject, int limit);

    /** Messages of a conversation, oldest first; at most the {@code limit} most recent ones. */
    List<StoredMessage> messages(UUID conversationId, int limit);

    void save(UUID tenantId, StoredMessage message);

    /** Sets updated_at to now and, if {@code newTitle} is not null, the title. */
    void touch(UUID conversationId, String newTitle);

    /** The message and the conversation it belongs to (to check the owner), if it is in this tenant. */
    Optional<MessageInConversation> findMessage(UUID tenantId, UUID messageId);

    /** Inserts or replaces the user's feedback on the message. */
    void saveFeedback(UUID tenantId, Feedback feedback);

    record MessageInConversation(StoredMessage message, Conversation conversation) {
    }
}
