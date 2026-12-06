package com.tmd.backend.domain.user;

public enum AuthProvider {
    // 기존 DB의 provider 값을 읽기 위한 호환용 값 포함. 신규 가입은 LOCAL만 허용한다.
    LOCAL, GOOGLE, KAKAO, NAVER
}
