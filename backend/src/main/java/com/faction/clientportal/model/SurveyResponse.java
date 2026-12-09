package com.faction.clientportal.model;

import org.hibernate.type.SqlTypes;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SurveyResponse {
    private String questionId;
    private String questionText;
    private SurveyFieldType fieldType;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> dropdownOptions;
    private String answer;
    private String previousAnswer;
    private int order;

    /** Whether the answer differs from the reopen baseline; blank and whitespace-only equal null. */
    public boolean answerChanged() {
        return !java.util.Objects.equals(blankToNull(answer), blankToNull(previousAnswer));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
