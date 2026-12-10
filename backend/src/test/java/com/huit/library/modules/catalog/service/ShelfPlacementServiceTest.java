package com.huit.library.modules.catalog.service;

import com.huit.library.modules.catalog.entity.BookCopyEntity;
import com.huit.library.modules.catalog.entity.BookshelfEntity;
import com.huit.library.modules.catalog.entity.FloorEntity;
import com.huit.library.modules.catalog.entity.ShelfEntity;
import com.huit.library.modules.catalog.entity.ShelfSubjectRuleEntity;
import com.huit.library.modules.catalog.repository.BookCopyRepository;
import com.huit.library.modules.catalog.repository.ShelfSubjectRuleRepository;
import com.huit.library.modules.recommendation.entity.RecommendationSubjectEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShelfPlacementServiceTest {
    private ShelfSubjectRuleRepository ruleRepository;
    private BookCopyRepository copyRepository;
    private ShelfPlacementService service;

    @BeforeEach
    void setUp() {
        ruleRepository = mock(ShelfSubjectRuleRepository.class);
        copyRepository = mock(BookCopyRepository.class);
        service = new ShelfPlacementService(ruleRepository, copyRepository);
    }

    @Test
    void prioritizesExistingCopyShelfOverLowerIdMatchingShelf() {
        ShelfEntity shelf1 = shelf(1L, 1L, "Kệ 1", 1L, "Tầng 1", "Ngăn 1");
        ShelfEntity shelf29 = shelf(29L, 7L, "Kệ 7", 3L, "Tầng 3", "Ngăn 4");
        RecommendationSubjectEntity subject = subject("SHELF_UNCLASSIFIED", "Chờ phân loại");

        when(ruleRepository.findMatchingPlacementRules(29L))
                .thenReturn(List.of(rule(shelf1, subject), rule(shelf29, subject)));
        when(copyRepository.findByBookId(29L))
                .thenReturn(List.of(copy("BC-29-1", 29L, shelf29)));

        List<ShelfPlacementService.Placement> placements = service.candidates(29L);

        assertThat(placements).hasSize(2);
        assertThat(placements.get(0).shelfId()).isEqualTo(29L);
        assertThat(placements.get(1).shelfId()).isEqualTo(1L);
    }

    @Test
    void keepsDefaultOrderWhenBookHasNoExistingCopies() {
        ShelfEntity shelf1 = shelf(1L, 1L, "Kệ 1", 1L, "Tầng 1", "Ngăn 1");
        ShelfEntity shelf29 = shelf(29L, 7L, "Kệ 7", 3L, "Tầng 3", "Ngăn 4");
        RecommendationSubjectEntity subject = subject("SHELF_UNCLASSIFIED", "Chờ phân loại");

        when(ruleRepository.findMatchingPlacementRules(29L))
                .thenReturn(List.of(rule(shelf1, subject), rule(shelf29, subject)));
        when(copyRepository.findByBookId(29L)).thenReturn(List.of());

        List<ShelfPlacementService.Placement> placements = service.candidates(29L);

        assertThat(placements).hasSize(2);
        assertThat(placements.get(0).shelfId()).isEqualTo(1L);
        assertThat(placements.get(1).shelfId()).isEqualTo(29L);
    }

    @Test
    void ignoresExistingCopyShelfThatDoesNotMatchRules() {
        ShelfEntity shelf1 = shelf(1L, 1L, "Kệ 1", 1L, "Tầng 1", "Ngăn 1");
        ShelfEntity shelf99 = shelf(99L, 9L, "Kệ 9", 4L, "Tầng 4", "Ngăn 9");
        RecommendationSubjectEntity subject = subject("IT_DATA_AI", "CNTT");

        when(ruleRepository.findMatchingPlacementRules(29L))
                .thenReturn(List.of(rule(shelf1, subject)));
        when(copyRepository.findByBookId(29L))
                .thenReturn(List.of(copy("BC-29-1", 29L, shelf99)));

        List<ShelfPlacementService.Placement> placements = service.candidates(29L);

        assertThat(placements).hasSize(1);
        assertThat(placements.get(0).shelfId()).isEqualTo(1L);
    }

    private static ShelfEntity shelf(
            Long shelfId,
            Long bookshelfId,
            String bookshelfName,
            Long floorId,
            String floorName,
            String shelfName) {
        FloorEntity floor = new FloorEntity();
        floor.setFloorId(floorId);
        floor.setName(floorName);

        BookshelfEntity bookshelf = new BookshelfEntity();
        bookshelf.setBookshelfId(bookshelfId);
        bookshelf.setName(bookshelfName);
        bookshelf.setFloor(floor);

        ShelfEntity shelf = new ShelfEntity();
        shelf.setShelfId(shelfId);
        shelf.setName(shelfName);
        shelf.setBookshelf(bookshelf);
        return shelf;
    }

    private static RecommendationSubjectEntity subject(String code, String name) {
        RecommendationSubjectEntity subject = new RecommendationSubjectEntity();
        subject.setCode(code);
        subject.setName(name);
        subject.setActive(true);
        return subject;
    }

    private static ShelfSubjectRuleEntity rule(
            ShelfEntity shelf, RecommendationSubjectEntity subject) {
        ShelfSubjectRuleEntity rule = new ShelfSubjectRuleEntity();
        rule.setShelf(shelf);
        rule.setSubject(subject);
        rule.setActive(true);
        return rule;
    }

    private static BookCopyEntity copy(String barcode, Long bookId, ShelfEntity shelf) {
        BookCopyEntity copy = new BookCopyEntity();
        copy.setBarcode(barcode);
        copy.setBookId(bookId);
        copy.setShelf(shelf);
        copy.setStatus("AVAILABLE");
        return copy;
    }
}
