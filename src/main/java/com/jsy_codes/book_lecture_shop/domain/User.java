package com.jsy_codes.book_lecture_shop.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.jsy_codes.book_lecture_shop.domain.user.Role;
import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "users")
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String password;

    private String name;

    @Embedded
    private Address address;

    @Enumerated(EnumType.STRING)
    private Role role;

    @Embedded
    private PhoneNumber phoneNumber;

    @JsonIgnore
    @OneToMany(mappedBy = "user")
    @Builder.Default
    private List<Order> orders = new ArrayList<>();

    @Builder.Default
    private int orderCount = 0;  // 주문 횟수 저장

    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        createdAt = LocalDateTime.now();
        if (role == null) role = role.USER;
    }
    public void changePassword(String encodedPassword) {
        this.password = encodedPassword;
    }


}
