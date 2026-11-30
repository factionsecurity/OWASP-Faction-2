package com.faction.clientportal.event;

/** Published after a user is deleted, so extensions can drop anything they hold on that user's behalf. */
public record UserDeletedEvent(String userId) {}
