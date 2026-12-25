package com.barrierfree.bf.course.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.barrierfree.bf.course.domain.CourseCompanion;
import com.barrierfree.bf.course.domain.CourseDuration;
import com.barrierfree.bf.course.domain.CourseRegion;
import com.barrierfree.bf.course.domain.CourseTheme;
import com.barrierfree.bf.course.domain.RecommendationReasonGenerator;
import com.barrierfree.bf.course.dto.AiCourseGenerateRequest;
import com.barrierfree.bf.course.dto.CoursePlaceResponse;
import com.barrierfree.bf.course.entity.CoursePlace;
import com.barrierfree.bf.global.enums.MobilityType;
import com.barrierfree.bf.place.domain.PlaceCategory;
import com.barrierfree.bf.place.dto.PlaceSearchResponse;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecommendationReasonGeneratorTest {

  private static final List<String> BANNED_CAUTION_WORDS = List.of("확인", "주의", "문의", "유의");

  @Test
  void generatesFacilityBasedReasonFromConfirmedWheelchairFlagsLimitedToTwo() {
    PlaceSearchResponse.PlaceSummary place =
        placeWithFlags(
            PlaceCategory.TOUR_CULTURE,
            true,
            true,
            true,
            true,
            true,
            true,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    String reason =
        RecommendationReasonGenerator.generate(
            place,
            request(
                CourseCompanion.ALONE, List.of(MobilityType.WHEELCHAIR), CourseTheme.CULTURE_ART),
            0,
            null);

    assertThat(reason).isEqualTo("휠체어 출입구·경사로 이용 가능");
  }

  @Test
  void selectsMobilityTypeWithMostConfirmedFacilitiesAndIgnoresNulls() {
    PlaceSearchResponse.PlaceSummary place =
        placeWithFlags(
            PlaceCategory.TOUR_CULTURE,
            null,
            null,
            null,
            null,
            null,
            null,
            true,
            true,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    String reason =
        RecommendationReasonGenerator.generate(
            place,
            request(
                CourseCompanion.COUPLE,
                Arrays.asList(null, MobilityType.WHEELCHAIR, MobilityType.VISUAL_IMPAIRMENT),
                CourseTheme.ATTRACTION),
            0,
            null);

    assertThat(reason).isEqualTo("음성 안내·점자블록 이용 가능");
  }

  @Test
  void neverClaimsUnverifiedFacilitiesOnFallbackPath() {
    PlaceSearchResponse.PlaceSummary placeWithoutFlags =
        placeWithFlags(
            PlaceCategory.PARK_TRAIL,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    String firstStopReason =
        RecommendationReasonGenerator.generate(
            placeWithoutFlags,
            request(
                CourseCompanion.FAMILY,
                List.of(MobilityType.WHEELCHAIR),
                CourseTheme.NATURE_HEALING),
            0,
            null);
    String nearbyNextStopReason =
        RecommendationReasonGenerator.generate(
            placeWithoutFlags,
            request(
                CourseCompanion.FAMILY,
                List.of(MobilityType.WHEELCHAIR),
                CourseTheme.NATURE_HEALING),
            1,
            450.0);

    assertThat(firstStopReason)
        .isEqualTo("가족과 함께 둘러보기 좋은 자연·휴식 명소")
        .doesNotContain("휠체어", "엘리베이터", "경사로", "화장실");
    assertThat(nearbyNextStopReason)
        .isEqualTo("이전 장소와 가까워 이동 부담이 적은 휴식 코스")
        .doesNotContain("휠체어", "엘리베이터", "경사로", "화장실");
  }

  @Test
  void neverProducesCautionWordingAcrossAllCombinations() {
    for (PlaceCategory category : PlaceCategory.values()) {
      String fallback = RecommendationReasonGenerator.fallbackForCategory(category);
      assertNoCautionWords(fallback);
      assertThat(fallback.length()).isLessThanOrEqualTo(60);

      PlaceSearchResponse.PlaceSummary place =
          placeWithFlags(
              category, null, null, null, null, null, null, null, null, null, null, null, null,
              null, null, null);
      for (CourseCompanion companion : CourseCompanion.values()) {
        for (CourseTheme theme : CourseTheme.values()) {
          for (MobilityType mobilityType : MobilityType.values()) {
            String first =
                RecommendationReasonGenerator.generate(
                    place, request(companion, List.of(mobilityType), theme), 0, null);
            String nearby =
                RecommendationReasonGenerator.generate(
                    place, request(companion, List.of(mobilityType), theme), 1, 600.0);
            assertNoCautionWords(first);
            assertNoCautionWords(nearby);
            assertThat(first.length()).isLessThanOrEqualTo(60);
            assertThat(nearby.length()).isLessThanOrEqualTo(60);
          }
        }
      }
    }
  }

  @Test
  void normalizesLegacyCautionTipsToPositiveReasonsAndPreservesCustomReasons() {
    String normalized =
        RecommendationReasonGenerator.normalizeLegacyCaution(
            "출입구 턱이나 휠체어 진입 가능 여부를 매장에 미리 확인하시면 좋습니다.", PlaceCategory.FOOD);
    assertNoCautionWords(normalized);
    assertThat(normalized).isEqualTo("일정 중 편하게 들르기 좋은 식사 코스");

    CoursePlace legacyPlace =
        CoursePlace.builder()
            .sequence(0)
            .name("기존 식당")
            .category(PlaceCategory.FOOD)
            .movingTip("출입구 턱이나 휠체어 진입 가능 여부를 매장에 미리 확인하시면 좋습니다.")
            .build();
    CoursePlaceResponse response = CoursePlaceResponse.from(legacyPlace);
    assertThat(response.recommendationReason()).isEqualTo("일정 중 편하게 들르기 좋은 식사 코스");
    assertThat(response.movingTip()).isEqualTo("일정 중 편하게 들르기 좋은 식사 코스");

    String preserved =
        RecommendationReasonGenerator.normalizeLegacyCaution(
            "휠체어 출입구·엘리베이터 이용 가능", PlaceCategory.TOUR_CULTURE);
    assertThat(preserved).isEqualTo("휠체어 출입구·엘리베이터 이용 가능");
  }

  @Test
  void handlesOtherMobilityTypeByUsingConfirmedGeneralFacilitiesOrFallback() {
    PlaceSearchResponse.PlaceSummary withElevator =
        placeWithFlags(
            PlaceCategory.TOUR_CULTURE,
            null,
            null,
            null,
            null,
            true,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    var generated =
        RecommendationReasonGenerator.generateWithMeta(
            withElevator,
            request(CourseCompanion.ALONE, List.of(MobilityType.OTHER), CourseTheme.CULTURE_ART),
            0,
            null);
    assertThat(generated.reason()).isEqualTo("엘리베이터 이용 가능");
    assertThat(generated.accessibilityMatched()).isTrue();
  }

  @Test
  void sanitizesControlAndUnicodeFormatCharactersAndBlankInput() {
    assertThat(RecommendationReasonGenerator.sanitize("  휠체어\u200B 출입구\u202E\n\t 이용 가능  "))
        .isEqualTo("휠체어 출입구 이용 가능");
    assertThat(RecommendationReasonGenerator.sanitize("   \n\t\u200B  ")).isNull();
    assertThat(RecommendationReasonGenerator.sanitize(null)).isNull();
  }

  private void assertNoCautionWords(String reason) {
    assertThat(reason).isNotBlank();
    for (String banned : BANNED_CAUTION_WORDS) {
      assertThat(reason).doesNotContain(banned);
    }
  }

  private AiCourseGenerateRequest request(
      CourseCompanion companion, List<MobilityType> mobilityTypes, CourseTheme theme) {
    return new AiCourseGenerateRequest(
        CourseRegion.SEOUL, companion, mobilityTypes, theme, CourseDuration.HALF_DAY);
  }

  private PlaceSearchResponse.PlaceSummary placeWithFlags(
      PlaceCategory category,
      Boolean wheelchairEntrance,
      Boolean wheelchairParking,
      Boolean wheelchairRestroom,
      Boolean wheelchairSeating,
      Boolean elevator,
      Boolean ramp,
      Boolean voiceGuidance,
      Boolean brailleBlock,
      Boolean hearingSupport,
      Boolean strollerRental,
      Boolean nursingRoom,
      Boolean wheelchairRental,
      Boolean signLanguage,
      Boolean restArea,
      Boolean subtitleService) {
    return new PlaceSearchResponse.PlaceSummary(
        "place-1",
        "테스트 장소",
        "서울시",
        37.5665,
        126.9780,
        category,
        category.getLabel(),
        null,
        null,
        null,
        null,
        wheelchairEntrance,
        wheelchairParking,
        wheelchairRestroom,
        wheelchairSeating,
        elevator,
        ramp,
        voiceGuidance,
        brailleBlock,
        hearingSupport,
        strollerRental,
        nursingRoom,
        wheelchairRental,
        signLanguage,
        restArea,
        subtitleService,
        null,
        null,
        List.of());
  }
}
