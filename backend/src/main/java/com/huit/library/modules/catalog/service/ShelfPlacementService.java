package com.huit.library.modules.catalog.service;

import com.huit.library.modules.catalog.entity.BookCopyEntity;
import com.huit.library.modules.catalog.entity.ShelfEntity;
import com.huit.library.modules.catalog.repository.BookCopyRepository;
import com.huit.library.modules.catalog.repository.ShelfSubjectRuleRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ShelfPlacementService {
    public record Placement(
            Long shelfId,
            Long bookshelfId,
            Long floorId,
            String shelfName,
            String bookshelfName,
            String floorName,
            String subjectName) {}

    private final ShelfSubjectRuleRepository rules;
    private final BookCopyRepository copies;

    @Autowired
    public ShelfPlacementService(
            ShelfSubjectRuleRepository rules,
            ObjectProvider<BookCopyRepository> copiesProvider) {
        this(rules, copiesProvider == null ? null : copiesProvider.getIfAvailable());
    }

    public ShelfPlacementService(ShelfSubjectRuleRepository rules, BookCopyRepository copies) {
        this.rules = rules;
        this.copies = copies;
    }

    public ShelfPlacementService(ShelfSubjectRuleRepository rules) {
        this(rules, (BookCopyRepository) null);
    }

    @Transactional(readOnly = true)
    public List<Placement> candidates(Long bookId) {
        Map<Long, Placement> result = new LinkedHashMap<>();
        for (var rule : rules.findMatchingPlacementRules(bookId)) {
            var shelf = rule.getShelf();
            var bookshelf = shelf.getBookshelf();
            var floor = bookshelf.getFloor();
            result.putIfAbsent(
                    shelf.getShelfId(),
                    new Placement(
                            shelf.getShelfId(),
                            bookshelf.getBookshelfId(),
                            floor.getFloorId(),
                            shelf.getName(),
                            bookshelf.getName(),
                            floor.getName(),
                            rule.getSubject().getName()));
        }
        if (copies != null && result.size() > 1) {
            Set<Long> existingShelfIds =
                    copies.findByBookId(bookId).stream()
                            .map(BookCopyEntity::getShelf)
                            .filter(Objects::nonNull)
                            .map(ShelfEntity::getShelfId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
            if (!existingShelfIds.isEmpty()) {
                List<Placement> prioritized = new ArrayList<>(result.size());
                List<Placement> others = new ArrayList<>(result.size());
                for (Placement placement : result.values()) {
                    if (existingShelfIds.contains(placement.shelfId())) {
                        prioritized.add(placement);
                    } else {
                        others.add(placement);
                    }
                }
                if (!prioritized.isEmpty()) {
                    prioritized.addAll(others);
                    return List.copyOf(prioritized);
                }
            }
        }
        return List.copyOf(result.values());
    }

    @Transactional(readOnly = true)
    public void requireAllowed(Long bookId, Long shelfId) {
        if (rules.allowsPlacement(shelfId, bookId)) {
            return;
        }
        if (!rules.hasActiveRules(shelfId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Admin cần cấu hình chủ đề cho ngăn trước khi xếp sách");
        }
        throw new ResponseStatusException(
                HttpStatus.CONFLICT, "Đầu sách không thuộc chủ đề được phép xếp tại ngăn này");
    }
}
