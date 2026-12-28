package com.shiprule.review;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ManualReviewRepository extends JpaRepository<ManualReview, Long> {

    Page<ManualReview> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);

    Page<ManualReview> findByStatusOrderByCreatedAtDescIdDesc(ReviewStatus status, Pageable pageable);

    long countByStatus(ReviewStatus status);
}
