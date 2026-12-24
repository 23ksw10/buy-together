package com.together.buytogether.product.service;

import static com.together.buytogether.common.lock.LockNumberConstants.LOCK_WAIT_MILLI_SECOND;

import org.springframework.stereotype.Service;

import com.together.buytogether.common.lock.OptimisticLockFacade;
import com.together.buytogether.common.utils.ResponseDTO;
import com.together.buytogether.product.dto.request.UpdateProductDTO;
import com.together.buytogether.product.dto.response.UpdateProductResponseDTO;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ProductFacade {

	private final ProductService productService;
	private final OptimisticLockFacade optimisticLockFacade;

	public ResponseDTO<UpdateProductResponseDTO> updateProduct(
		Long memberId,
		Long productId,
		UpdateProductDTO updateProductDTO) {
		return optimisticLockFacade.executeWithRetry(LOCK_WAIT_MILLI_SECOND,
			() -> productService.updateProduct(memberId, productId, updateProductDTO));
	}

	public ResponseDTO<String> deleteProduct(Long memberId, Long productId) {
		return optimisticLockFacade.executeWithRetry(LOCK_WAIT_MILLI_SECOND,
			() -> productService.deleteProduct(memberId, productId));
	}
}
