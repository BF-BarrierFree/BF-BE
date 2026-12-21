package com.barrierfree.bf.user.service;

import com.barrierfree.bf.global.auth.JwtProvider;
import com.barrierfree.bf.global.enums.Role;
import com.barrierfree.bf.global.exception.CustomException;
import com.barrierfree.bf.global.exception.ErrorCode;
import com.barrierfree.bf.global.service.ImageService;
import com.barrierfree.bf.user.dto.*;
import com.barrierfree.bf.user.entity.User;
import com.barrierfree.bf.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class UserService {

  private final UserRepository userRepository;
  private final UserTermService userTermService;
  private final JwtProvider jwtProvider;
  private final ImageService imageService;

  /** GUEST 유저의 온보딩(추가 정보 입력 및 약관 동의)을 처리하고 USER 권한으로 승격합니다. */
  @Transactional
  public OnboardingResponse onboarding(Long userId, OnboardingRequest request) {
    // 1. 유저 조회
    User user =
        userRepository
            .findByIdAndIsDeletedFalse(userId)
            .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

    // 2. 온보딩 자격 검증 (GUEST 유저만 온보딩 가능)
    if (user.getRole() != Role.GUEST) {
      throw new CustomException(ErrorCode.ONBOARDING_ALREADY_COMPLETED);
    }

    // 3. 닉네임 중복 검증
    if (userRepository.existsByNickname(request.getNickname())) {
      throw new CustomException(ErrorCode.NICKNAME_DUPLICATED);
    }

    // 4. 약관 동의 처리 (UserTermService로 역할 위임)
    userTermService.saveOnboardingAgreements(userId, request.getAgreedTermIds());

    // 5. 온보딩 정보 업데이트 (닉네임, 다중 선택 항목) 및 권한 승격(GUEST -> USER)
    user.completeOnboarding(
        request.getNickname(), request.getMobilities(), request.getFacilities());

    // 6. 권한이 USER로 승격되었으므로 새로운 Access/Refresh JWT 토큰 발급
    String newAccessToken = jwtProvider.generateAccessToken(user);
    String newRefreshToken = jwtProvider.generateRefreshToken(user);

    // 새 Refresh Token DB 반영
    user.updateRefreshToken(newRefreshToken);

    // 7. 응답 DTO 반환
    return OnboardingResponse.builder()
        .accessToken(newAccessToken)
        .refreshToken(newRefreshToken)
        .nickname(user.getNickname())
        .role(user.getRole())
        .build();
  }

  /** 닉네임 사용 가능 여부(중복 여부)를 확인합니다. */
  @Transactional(readOnly = true)
  public NicknameCheckResponse checkNicknameAvailability(String nickname) {
    // 존재하면 false(사용 불가), 존재하지 않으면 true(사용 가능) 반환
    boolean isAvailable = !userRepository.existsByNickname(nickname);
    return new NicknameCheckResponse(isAvailable);
  }

  /** 내 프로필 정보(마이페이지)를 조회합니다. */
  @Transactional(readOnly = true)
  public UserProfileResponse getMyProfile(Long userId) {
    User user =
        userRepository
            .findByIdAndIsDeletedFalse(userId)
            .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

    return UserProfileResponse.builder()
        .nickname(user.getNickname())
        .profileImageUrl(user.getProfileImageUrl())
        .createdAt(user.getCreatedAt())
        .updatedAt(user.getUpdatedAt())
        .role(user.getRole())
        .mobilities(user.getMobilities())
        .facilities(user.getFacilities())
        .build();
  }

  /** 내 프로필 정보(닉네임, 다중 선택 항목)를 수정합니다. */
  @Transactional
  public void updateMyProfile(Long userId, UserUpdateRequest request) {
    User user =
        userRepository
            .findByIdAndIsDeletedFalse(userId)
            .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

    // 기존 닉네임과 다를 경우에만 중복 검사 수행
    if (!user.getNickname().equals(request.getNickname())
        && userRepository.existsByNickname(request.getNickname())) {
      throw new CustomException(ErrorCode.NICKNAME_DUPLICATED);
    }

    user.updateProfile(request.getNickname(), request.getMobilities(), request.getFacilities());
  }

  /** 프로필 이미지를 등록하거나 기존 이미지를 새 이미지로 교체합니다. */
  @Transactional
  public UserProfileImageResponse updateMyProfileImage(Long userId, MultipartFile image) {
    if (image == null || image.isEmpty()) {
      throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
    }

    User user =
        userRepository
            .findByIdAndIsDeletedFalse(userId)
            .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

    String replacedObjectKey = imageService.extractObjectKey(user.getProfileImageUrl());
    ImageService.UploadedImage uploadedImage = imageService.uploadImage("profiles", image);

    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            if (replacedObjectKey != null && !replacedObjectKey.equals(uploadedImage.objectKey())) {
              imageService.deleteImage(replacedObjectKey);
            }
          }

          @Override
          public void afterCompletion(int status) {
            if (status != STATUS_COMMITTED) {
              imageService.deleteImage(uploadedImage.objectKey());
            }
          }
        });

    user.updateProfileImage(uploadedImage.publicUrl());

    return UserProfileImageResponse.builder().profileImageUrl(uploadedImage.publicUrl()).build();
  }

  /** 내 선호 필터 정보(온보딩 결과)를 조회합니다. */
  @Transactional(readOnly = true)
  public UserPreferenceResponse getPreferences(Long userId) {
    User user =
        userRepository
            .findByIdAndIsDeletedFalse(userId)
            .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

    return new UserPreferenceResponse(
        user.getId(),
        user.getNickname(),
        user.getRole(),
        user.getMobilities(),
        user.getFacilities());
  }

  /** 회원 탈퇴 처리를 수행합니다. (Soft Delete 및 개인정보 마스킹) */
  @Transactional
  public void withdraw(Long userId) {
    User user =
        userRepository
            .findByIdAndIsDeletedFalse(userId)
            .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

    // 탈퇴한 유저의 닉네임을 "삭제된사용자_UUID" 형태로 마스킹하여 다른 유저가 해당 닉네임을 사용할 수 있도록 함
    String maskedNickname = "탈퇴유저_" + java.util.UUID.randomUUID().toString();

    user.softDelete(maskedNickname, null);
  }

  /** 내 선호 필터 정보만 단독으로 수정합니다. (부분 업데이트 지원) */
  @Transactional
  public void updateMyPreferences(Long userId, UserPreferenceUpdateRequest request) {
    User user =
        userRepository
            .findByIdAndIsDeletedFalse(userId)
            .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

    // Entity의 편의 메서드를 호출하여 상태 업데이트 (더티 체킹으로 자동 저장됨)
    user.updatePreferences(request.getMobilities(), request.getFacilities());
  }
}
