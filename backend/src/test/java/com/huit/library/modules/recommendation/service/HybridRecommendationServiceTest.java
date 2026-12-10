package com.huit.library.modules.recommendation.service;

import com.huit.library.modules.auth.entity.UserEntity;
import com.huit.library.modules.auth.repository.UserRepository;
import com.huit.library.modules.catalog.entity.BookEntity;
import com.huit.library.modules.catalog.entity.CategoryEntity;
import com.huit.library.modules.catalog.repository.BookRepository;
import com.huit.library.modules.circulation.repository.LoanDetailRepository;
import com.huit.library.modules.circulation.repository.UserBookInteractionProjection;
import com.huit.library.modules.recommendation.config.RecommendationProperties;
import com.huit.library.modules.recommendation.dto.RecommendationResponseDTO;
import com.huit.library.modules.recommendation.entity.BookSubjectAssignmentEntity;
import com.huit.library.modules.recommendation.entity.DepartmentSubjectAffinityEntity;
import com.huit.library.modules.recommendation.entity.RecommendationSubjectEntity;
import com.huit.library.modules.recommendation.repository.BookSubjectAssignmentRepository;
import com.huit.library.modules.recommendation.repository.DepartmentSubjectAffinityRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HybridRecommendationServiceTest {
    @Test
    void coldStartRanksDepartmentBookAndExplainsReason() {
        Fixture fixture = new Fixture();
        UUID userId = UUID.randomUUID();
        UserEntity user = user(userId, "Công nghệ thông tin");
        RecommendationSubjectEntity itSubject = subject(10L, "IT_DATA_AI", "Công nghệ thông tin");
        BookEntity itBook = book(2L, "Lập trình Java", "Công nghệ thông tin");
        BookEntity literatureBook = book(3L, "Văn học Việt Nam", "Văn học");

        DepartmentSubjectAffinityEntity affinity = new DepartmentSubjectAffinityEntity();
        affinity.setSubject(itSubject);
        affinity.setWeight(BigDecimal.ONE);
        BookSubjectAssignmentEntity assignment = assignment(itBook, itSubject, "1.000");

        when(fixture.userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(fixture.loanRepository.findUserBookInteractions(any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(fixture.cacheService.get(any(), anyInt(), any())).thenReturn(Optional.empty());
        when(fixture.departmentRepository.findByDepartmentKeyAndActiveTrueOrderByWeightDesc(
                        "cong nghe thong tin"))
                .thenReturn(List.of(affinity));
        when(fixture.subjectRepository.findCandidateBooksBySubjects(any(), any(Pageable.class)))
                .thenReturn(List.of(itBook));
        when(fixture.bookRepository.findRecommendationFallback(any(Pageable.class)))
                .thenReturn(List.of(literatureBook));
        when(fixture.subjectRepository.findByBook_BookIdIn(any())).thenReturn(List.of(assignment));

        RecommendationResponseDTO response =
                fixture.service.getPersonalizedRecommendations(userId, 2);

        assertThat(response.method()).isEqualTo("HYBRID_COLD_START");
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).bookId()).isEqualTo(2L);
        assertThat(response.items().get(0).departmentScore()).isEqualTo(1.0);
        assertThat(response.items().get(0).reason()).contains("chuyên ngành");
        verify(fixture.cacheService).put(any(), anyInt(), any(), any());
    }

    @Test
    void personalizedRankingExcludesPreviouslyBorrowedBooks() {
        Fixture fixture = new Fixture();
        UUID userId = UUID.randomUUID();
        UserEntity user = user(userId, null);
        BookEntity borrowed = book(1L, "Lập trình Java căn bản", "Công nghệ thông tin");
        BookEntity relevant = book(2L, "Java Spring thực hành", "Công nghệ thông tin");
        BookEntity unrelated = book(3L, "Hóa sinh thực phẩm", "Công nghệ thông tin");
        UserBookInteractionProjection interaction = interaction(1L, 2, 1);

        when(fixture.userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(fixture.loanRepository.findUserBookInteractions(any(), any(Pageable.class)))
                .thenReturn(List.of(interaction));
        when(fixture.cacheService.get(any(), anyInt(), any())).thenReturn(Optional.empty());
        when(fixture.bookRepository.findAllById(any()))
                .thenAnswer(
                        invocation -> {
                            List<Long> ids = new ArrayList<>();
                            invocation.<Iterable<Long>>getArgument(0).forEach(ids::add);
                            return ids.contains(1L) ? List.of(borrowed) : List.of();
                        });
        when(fixture.subjectRepository.findByBook_BookIdIn(any())).thenReturn(List.of());
        when(fixture.bookRepository.findByCategory_CategoryIdInOrderByBookIdAsc(
                        any(), any(Pageable.class)))
                .thenReturn(List.of(borrowed, relevant, unrelated));

        RecommendationResponseDTO response =
                fixture.service.getPersonalizedRecommendations(userId, 2);

        assertThat(response.method()).isEqualTo("HYBRID_PERSONALIZED");
        assertThat(response.items()).noneMatch(item -> item.bookId().equals(1L));
        assertThat(response.items().get(0).bookId()).isEqualTo(2L);
        assertThat(response.items().get(0).contentScore()).isPositive();
    }

    @Test
    void loadsCopyAvailabilityOnceForTopLimitOnly() {
        Fixture fixture = new Fixture();
        UUID userId = UUID.randomUUID();
        UserEntity user = user(userId, "Công nghệ thông tin");
        RecommendationSubjectEntity itSubject = subject(10L, "IT_DATA_AI", "Công nghệ thông tin");
        BookEntity topBook1 = book(11L, "Kiến trúc hệ thống phân tán", "Công nghệ thông tin");
        BookEntity topBook2 = book(12L, "Cơ sở dữ liệu nâng cao", "Công nghệ thông tin");
        BookEntity extraBook3 = book(13L, "Văn học dân gian", "Văn học");
        BookEntity extraBook4 = book(14L, "Lịch sử mỹ thuật", "Lịch sử");

        DepartmentSubjectAffinityEntity affinity = new DepartmentSubjectAffinityEntity();
        affinity.setSubject(itSubject);
        affinity.setWeight(BigDecimal.ONE);
        BookSubjectAssignmentEntity assign1 = assignment(topBook1, itSubject, "1.000");
        BookSubjectAssignmentEntity assign2 = assignment(topBook2, itSubject, "0.800");

        when(fixture.userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(fixture.loanRepository.findUserBookInteractions(any(), any(Pageable.class)))
                .thenReturn(List.of());
        when(fixture.cacheService.get(any(), anyInt(), any())).thenReturn(Optional.empty());
        when(fixture.departmentRepository.findByDepartmentKeyAndActiveTrueOrderByWeightDesc(
                        "cong nghe thong tin"))
                .thenReturn(List.of(affinity));
        when(fixture.subjectRepository.findCandidateBooksBySubjects(any(), any(Pageable.class)))
                .thenReturn(List.of(topBook1, topBook2));
        when(fixture.bookRepository.findRecommendationFallback(any(Pageable.class)))
                .thenReturn(List.of(extraBook3, extraBook4));
        when(fixture.subjectRepository.findByBook_BookIdIn(any()))
                .thenReturn(List.of(assign1, assign2));
        when(fixture.bookCopyRepository.countCopyAvailabilityByBookIds(any()))
                .thenReturn(List.of(new Object[] {11L, 3L, 2L}, new Object[] {12L, 1L, 0L}));

        RecommendationResponseDTO response =
                fixture.service.getPersonalizedRecommendations(userId, 2);

        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).bookId()).isEqualTo(11L);
        assertThat(response.items().get(0).copies()).isEqualTo(3L);
        assertThat(response.items().get(0).availableCopies()).isEqualTo(2L);
        assertThat(response.items().get(0).status()).isEqualTo("available");
        assertThat(response.items().get(1).bookId()).isEqualTo(12L);
        assertThat(response.items().get(1).copies()).isEqualTo(1L);
        assertThat(response.items().get(1).availableCopies()).isEqualTo(0L);
        assertThat(response.items().get(1).status()).isEqualTo("out_of_stock");

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<java.util.Collection<Long>> captor =
                org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        verify(fixture.bookCopyRepository).countCopyAvailabilityByBookIds(captor.capture());
        assertThat(captor.getValue()).containsExactly(11L, 12L);
        verify(fixture.bookCopyRepository, never()).findByBookId(anyLong());
        verify(fixture.bookCopyRepository, never()).countByBookIdAndStatus(anyLong(), anyString());
    }

    private static class Fixture {
        private final BookRepository bookRepository = mock(BookRepository.class);
        private final com.huit.library.modules.catalog.repository.BookCopyRepository
                bookCopyRepository =
                        mock(com.huit.library.modules.catalog.repository.BookCopyRepository.class);
        private final LoanDetailRepository loanRepository = mock(LoanDetailRepository.class);
        private final UserRepository userRepository = mock(UserRepository.class);
        private final BookSubjectAssignmentRepository subjectRepository =
                mock(BookSubjectAssignmentRepository.class);
        private final DepartmentSubjectAffinityRepository departmentRepository =
                mock(DepartmentSubjectAffinityRepository.class);
        private final RecommendationCacheService cacheService =
                mock(RecommendationCacheService.class);
        private final RecommendationProperties properties = new RecommendationProperties();
        private final HybridRecommendationService service =
                new HybridRecommendationService(
                        bookRepository,
                        bookCopyRepository,
                        loanRepository,
                        userRepository,
                        subjectRepository,
                        departmentRepository,
                        new TfIdfSimilarityEngine(),
                        cacheService,
                        properties);
    }

    private UserEntity user(UUID id, String department) {
        UserEntity user = new UserEntity();
        user.setUserId(id);
        user.setDepartment(department);
        return user;
    }

    private RecommendationSubjectEntity subject(Long id, String code, String name) {
        RecommendationSubjectEntity subject = new RecommendationSubjectEntity();
        subject.setSubjectId(id);
        subject.setCode(code);
        subject.setName(name);
        return subject;
    }

    private BookSubjectAssignmentEntity assignment(
            BookEntity book, RecommendationSubjectEntity subject, String confidence) {
        BookSubjectAssignmentEntity assignment = new BookSubjectAssignmentEntity();
        assignment.setBook(book);
        assignment.setSubject(subject);
        assignment.setConfidence(new BigDecimal(confidence));
        return assignment;
    }

    private BookEntity book(Long id, String title, String categoryName) {
        CategoryEntity category = new CategoryEntity();
        category.setCategoryId(9L);
        category.setName(categoryName);
        BookEntity book = new BookEntity();
        book.setBookId(id);
        book.setTitle(title);
        book.setCategory(category);
        return book;
    }

    private UserBookInteractionProjection interaction(
            Long bookId, long borrowCount, long renewalCount) {
        return new UserBookInteractionProjection() {
            @Override
            public Long getBookId() {
                return bookId;
            }

            @Override
            public long getBorrowCount() {
                return borrowCount;
            }

            @Override
            public long getRenewalCount() {
                return renewalCount;
            }

            @Override
            public LocalDateTime getLastInteractedAt() {
                return LocalDateTime.now().minusDays(2);
            }
        };
    }
}
