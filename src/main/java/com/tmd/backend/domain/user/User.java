package com.tmd.backend.domain.user;

import com.tmd.backend.domain.pet.Pet;
import com.tmd.backend.domain.review.Review;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "\"user\"", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"email", "provider"})
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String email;

    // 기존 회원 데이터와의 호환성을 위해 nullable 스키마 유지
    private String password;

    @Column(nullable = false, length = 20)
    private String nickname;  // [수정] 필드 추가: 로컬 회원가입 시 사용자가 직접 입력하는 닉네임

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AuthProvider provider;

    // 기존 DB 호환용 컬럼. 신규 회원은 사용하지 않는다.
    private String providerId;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Pet> pets = new ArrayList<>();

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Review> reviews = new ArrayList<>();

    @Builder
    private User(String email, String password, AuthProvider provider, String providerId, String nickname) {
        this.email = email;
        this.password = password;
        this.nickname=nickname;
        this.provider = provider;
        this.providerId = providerId;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }

    // 로컬 회원가입 생성 팩토리 메서드
    public static User createLocal(String email, String encodedPassword, String nickname) {
        return User.builder()
            .email(email)
            .password(encodedPassword)
            .nickname(nickname)
            .provider(AuthProvider.LOCAL)
            .build();
    }

}
