package com.tmd.backend.controller;

import com.tmd.backend.dto.response.SuccessResponseDto;
import com.tmd.backend.service.place.sync.SeedService;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@Tag(name = "백엔드용 초기 Seed 설정 Controller ", description = "시딩 API")
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "seed.manual.enabled", havingValue = "true")
public class SeedController {
    private final SeedService seedService;

    // Step 1: TourAPI petTourSyncList2 → Place 테이블 적재
    @PostMapping("/seed/places")
    public ResponseEntity<SuccessResponseDto<Void>> seedPlaces() {
        log.info("장소 시딩 요청");
        seedService.seedAllPlaces();
        return ResponseEntity.accepted()
            .body(SuccessResponseDto.successWithoutData("장소 시딩 시작 (백그라운드 실행, 로그 확인)"));
    }

    // Step 2: detailPetTour2 → PlacePetInfo 테이블 적재
    @PostMapping("/seed/pet-policies")
    public ResponseEntity<SuccessResponseDto<Void>> fetchPetPolicies() {
        log.info("반려동물 정책 원본 수집 요청");
        seedService.fetchPetPolicies();
        return ResponseEntity.accepted()
            .body(SuccessResponseDto.successWithoutData("정책 원본 수집 시작 (백그라운드 실행, 로그 확인)"));
    }

}
