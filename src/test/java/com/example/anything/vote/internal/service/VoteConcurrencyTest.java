package com.example.anything.vote.internal.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.anything.vote.internal.domain.BallotBox;
import com.example.anything.vote.internal.domain.VoteOption;
import com.example.anything.vote.internal.repository.BallotBoxRepository;
import com.example.anything.vote.internal.repository.VoteOptionRepository;
import com.example.anything.vote.internal.repository.VoteRecordRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
public class VoteConcurrencyTest {

    @Autowired private VoteService voteService;
    @Autowired private BallotBoxRepository ballotBoxRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private VoteRecordRepository voteRecordRepository;

    private Long testBallotBoxId;
    private final Long testMenuId = 1L;

    @BeforeEach
    void setUp() {
        // 데이터 정합성을 위해 이전 데이터 삭제
        voteRecordRepository.deleteAllInBatch();
        voteOptionRepository.deleteAllInBatch();
        ballotBoxRepository.deleteAllInBatch();

        // 1. 투표함 생성 및 즉시 DB 반영
        BallotBox ballotBox = BallotBox.create(100L, 1L, "테스트 투표", LocalDateTime.now().plusDays(1), 0.0, 0.0, "동두천");
        BallotBox savedBox = ballotBoxRepository.saveAndFlush(ballotBox);
        this.testBallotBoxId = savedBox.getId();

        // 2. 투표 옵션 생성 및 즉시 DB 반영
        VoteOption option = VoteOption.create(testMenuId, "김치찌개", savedBox);
        voteOptionRepository.saveAndFlush(option);
    }

    @Test
    @DisplayName("비관적 락 실효성 검증: 100명 동시 투표 시 정합성 테스트")
    void concurrencyTest() throws InterruptedException {
        int threadCount = 100;
        ExecutorService executorService = Executors.newFixedThreadPool(32);
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            long memberId = 1000L + i; // 중복 투표 방지
            executorService.execute(() -> {
                try {
                    // 서비스 로직 내부의 @Transactional이 각 스레드에서 작동함
                    voteService.castVote(memberId, testBallotBoxId, List.of(testMenuId));
                } catch (Exception e) {
                    System.err.println("투표 실패: " + e.getMessage());
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await();

        // 3. 검증: 락이 없는 메서드를 사용하여 트랜잭션 에러 회피
        VoteOption result = voteOptionRepository.findByBallotBox_IdAndMenuId(testBallotBoxId, testMenuId)
                .orElseThrow(() -> new RuntimeException("결과를 찾을 수 없습니다."));

        System.out.println("================================");
        System.out.println(">>> 최종 집계 결과: " + result.getCount());
        System.out.println("================================");

        // 락이 제대로 작동한다면 정확히 threadCount(100)가 나와야 함
        assertThat(result.getCount()).isEqualTo(threadCount);
    }
}