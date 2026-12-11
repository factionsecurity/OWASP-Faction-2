package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Body of PUT /applications/{id}/surveys/{surveyId}: answers to merge and/or a completion toggle. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UpdateApplicationSurveyRequest {
    private List<SurveyResponseDto> responses;
    private Boolean complete;
}
