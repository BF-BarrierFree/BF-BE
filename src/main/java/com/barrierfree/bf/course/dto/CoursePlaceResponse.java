package com.barrierfree.bf.course.dto;

import com.barrierfree.bf.course.domain.RecommendationReasonGenerator;
import com.barrierfree.bf.course.entity.CoursePlace;
import com.barrierfree.bf.place.domain.PlaceCategory;
import lombok.Builder;

@Builder
public record CoursePlaceResponse(
    Long id,
    Integer sequence,
    String name,
    PlaceCategory category,
    String address,
    Double latitude,
    Double longitude,
    String photoUrl,
    String distanceToNext,
    String recommendationReason,
    String movingTip) {
  public static CoursePlaceResponse from(CoursePlace place) {
    String normalizedReason =
        RecommendationReasonGenerator.normalizeLegacyCaution(
            place.getMovingTip(), place.getCategory());
    return CoursePlaceResponse.builder()
        .id(place.getId())
        .sequence(place.getSequence())
        .name(place.getName())
        .category(place.getCategory())
        .address(place.getAddress())
        .latitude(place.getLatitude())
        .longitude(place.getLongitude())
        .photoUrl(place.getPhotoUrl())
        .distanceToNext(place.getDistanceToNext())
        .recommendationReason(normalizedReason)
        .movingTip(normalizedReason)
        .build();
  }
}
