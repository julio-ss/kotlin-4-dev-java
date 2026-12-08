package br.jss.filezire.shared.dto

import kotlinx.serialization.Serializable

@Serializable
data class CategoryDto(
    val id: String,
    val name: String,
    val slug: String,
    val releaseNotesRequired: Boolean,
)

@Serializable
data class SaveCategoryRequest(
    val name: String,
    val slug: String,
    val releaseNotesRequired: Boolean,
)

@Serializable
data class ProductDto(
    val id: String,
    val categoryId: String,
    val name: String,
    val description: String,
    val active: Boolean,
)

@Serializable
data class SaveProductRequest(
    val categoryId: String,
    val name: String,
    val description: String = "",
    val active: Boolean = true,
)
