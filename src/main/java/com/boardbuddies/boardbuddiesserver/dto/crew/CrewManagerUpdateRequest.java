package com.boardbuddies.boardbuddiesserver.dto.crew;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Set;

/**
 * 크루 운영진 수정 요청
 */
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class CrewManagerUpdateRequest {

    /**
     * 운영진 학번 리스트
     */
    @JsonProperty("manager_list")
    private Set<String> managerList;
}
