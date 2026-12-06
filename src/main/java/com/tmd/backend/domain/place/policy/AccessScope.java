package com.tmd.backend.domain.place.policy;

public enum AccessScope {
    ALL, // 전 구역 동반 가능
    PARTIAL, // 일부 구역 동반 가능
    NONE, // 동반 불가
    UNKNOWN // 알 수 없음
}
