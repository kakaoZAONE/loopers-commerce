package com.loopers.infrastructure.ai;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record KakaoAiDto(@JsonProperty("run_id") String runId, List<Scene> scenes) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Scene(String type, String title,
                        @JsonProperty("use_shift") String useShift,
                        String channel,
                        @JsonProperty("made_thing") String madeThing,
                        @JsonProperty("child_logic") String childLogic,
                        @JsonProperty("child_says") String childSays,
                        String caption,
                        @JsonProperty("image_url") String imageUrl,
                        Boolean verified, Integer attempts, String error,
                        @JsonProperty("next_play") String nextPlay,
                        @JsonProperty("check_before_use") List<String> checkBeforeUse,
                        @JsonAlias({"appliedFeatures", "applied_features", "used_features"}) List<String> appliedFeatures,
                        @JsonAlias({"combinedMaterials", "combined_materials"}) List<String> combinedMaterials) {}
}
