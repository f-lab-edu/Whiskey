package com.whiskey.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.whiskey.domain.member.Member;
import com.whiskey.domain.member.dto.MemberInfo;
import com.whiskey.domain.member.enums.MemberStatus;
import com.whiskey.domain.member.repository.MemberRepository;
import com.whiskey.exception.BusinessException;
import com.whiskey.exception.CommonErrorCode;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

class MemberServiceTest {

    private final MemberRepository memberRepository = mock(MemberRepository.class);
    private final MemberService memberService = new MemberService(memberRepository, mock(PasswordEncoder.class));

    @Test
    @DisplayName("본인 회원정보는 조회할 수 있다")
    void getMemberById_본인_조회성공() {
        Member member = Member.builder()
            .memberName("홍길동")
            .email("hong@example.com")
            .passwordHash("hash")
            .status(MemberStatus.ACTIVE)
            .build();
        // id는 DB가 채우는 값이라 빌더로 넣을 수 없다
        ReflectionTestUtils.setField(member, "id", 1000L);
        // Long 캐시(-128~127) 밖의 값을 따로 박싱해, 경로 ID와 로그인 회원 ID가 값은 같고 인스턴스는 다른 실제 요청을 재현한다
        Long pathId = Long.valueOf(1000L);
        Long loginMemberId = Long.valueOf(1000L);
        when(memberRepository.findById(1000L)).thenReturn(Optional.of(member));

        MemberInfo memberInfo = memberService.getMemberById(pathId, loginMemberId);

        assertThat(memberInfo.id()).isEqualTo(pathId);
        assertThat(memberInfo.email()).isEqualTo("hong@example.com");
        assertThat(memberInfo.memberName()).isEqualTo("홍길동");
    }

    @Test
    @DisplayName("다른 회원의 정보를 조회하면 인가 실패(FORBIDDEN, 403)하고 회원을 조회하지 않는다")
    void getMemberById_다른회원_FORBIDDEN() {
        assertThatThrownBy(() -> memberService.getMemberById(1L, 2L))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> {
                BusinessException be = (BusinessException) ex;
                assertThat(be.getErrorCode()).isEqualTo(CommonErrorCode.FORBIDDEN);
                assertThat(be.getErrorCode().getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
            });

        verifyNoInteractions(memberRepository);
    }
}
