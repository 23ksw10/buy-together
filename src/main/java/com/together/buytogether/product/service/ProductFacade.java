package com.together.buytogether.product.service;

import org.springframework.stereotype.Service;

import com.together.buytogether.common.utils.ResponseDTO;
import com.together.buytogether.product.dto.request.UpdateProductDTO;
import com.together.buytogether.product.dto.response.UpdateProductResponseDTO;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ProductFacade {

	private final ProductService productService;
	private final ProductLock productLock;

	public ResponseDTO<UpdateProductResponseDTO> updateProduct(
		Long memberId,
		Long productId,
		UpdateProductDTO updateProductDTO) {
		return productLock.execute(productId,
			() -> productService.updateProduct(memberId, productId, updateProductDTO));
	}

	public ResponseDTO<String> deleteProduct(Long memberId, Long productId) {
		return productLock.execute(productId, () -> productService.deleteProduct(memberId, productId));
	}
}
