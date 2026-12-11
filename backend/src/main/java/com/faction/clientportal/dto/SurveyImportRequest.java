package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * Body of POST /application-surveys/import: one application's answers to one template, as read
 * from a row of an old questionnaire export.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SurveyImportRequest {
    /** Template name, matched case-insensitively; created when missing. */
    private String templateName;
    /** The application's App ID ({@code Application.appId}). */
    private String appId;
    /** Answers by question text, in sheet order. A question repeated in the list: the last one wins. */
    private List<Answer> answers;
    /** Optional completion date for the survey; none is invented when omitted. */
    private Instant completedAt;
    /** Optional name recorded as the completer; "Imported" when omitted. */
    private String completedBy;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Answer {
        private String question;
        private String answer;
    }
}
