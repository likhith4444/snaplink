package com.likhith.snaplink.repository;

import java.util.Optional;

import com.likhith.snaplink.domain.ShortUrl;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ShortUrlRepository extends JpaRepository<ShortUrl, Long> {

    Optional<ShortUrl> findByCode(String code);

    boolean existsByCode(String code);

    /** Single atomic UPDATE, so concurrent redirects never lose clicks. */
    @Transactional
    @Modifying
    @Query("update ShortUrl s set s.clickCount = s.clickCount + 1 where s.code = :code")
    int incrementClickCount(@Param("code") String code);

    @Transactional
    @Modifying
    @Query("delete from ShortUrl s where s.code = :code")
    int deleteByCode(@Param("code") String code);
}
