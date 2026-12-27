package com.together.buytogether.product.domain;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.together.buytogether.common.error.CustomException;
import com.together.buytogether.common.error.ErrorCode;

import jakarta.persistence.LockModeType;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {

	@Query("select p from Product p join fetch p.member")
	List<Product> findAll();

	@Query("select p from Product p join fetch p.member where p.productId = :productId")
	Optional<Product> findById(@Param("productId") Long productId);

	default Product getByProductId(Long productId) {
		return findById(productId).orElseThrow(
			() -> new CustomException(ErrorCode.PRODUCT_NOT_FOUND)
		);
	}

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from Product p where p.productId = :productId")
	Optional<Product> findByProductIdForUpdate(@Param("productId") Long productId);

	default Product getByProductIdForUpdate(Long productId) {
		return findByProductIdForUpdate(productId).orElseThrow(
			() -> new CustomException(ErrorCode.PRODUCT_NOT_FOUND)
		);
	}

	// MySQL은 SET을 왼쪽부터 적용하므로, status를 먼저 두어 증가 전 수량으로 품절 여부를 계산한다
	@Modifying
	@Query(value = """
		UPDATE product
		SET status = CASE WHEN sold_quantity + :quantity = max_quantity THEN 'SOLD_OUT' ELSE status END,
		    sold_quantity = sold_quantity + :quantity
		WHERE product_id = :productId
		  AND status = 'OPEN'
		  AND :quantity > 0
		  AND sold_quantity + :quantity <= max_quantity
		""", nativeQuery = true)
	int increaseSoldQuantityIfJoinable(@Param("productId") Long productId, @Param("quantity") Long quantity);

	@Modifying
	@Query(value = """
		UPDATE product
		SET status = CASE WHEN status = 'SOLD_OUT' THEN 'OPEN' ELSE status END,
		    sold_quantity = sold_quantity - :quantity
		WHERE product_id = :productId
		""", nativeQuery = true)
	void decreaseSoldQuantity(@Param("productId") Long productId, @Param("quantity") Long quantity);
}
