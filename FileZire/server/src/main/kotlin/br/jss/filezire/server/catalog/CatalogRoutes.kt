package br.jss.filezire.server.catalog

import br.jss.filezire.server.auth.authorized
import br.jss.filezire.server.auth.toUuidOrNotFound
import br.jss.filezire.server.auth.user
import br.jss.filezire.server.io
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.dto.SaveCategoryRequest
import br.jss.filezire.shared.dto.SaveProductRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put

fun Route.catalogRoutes(catalog: CatalogService) {
    authorized {
        get("/categories") { call.respond(io { catalog.categories() }) }
        get("/categories/{id}/products") {
            val id = call.parameters["id"].toUuidOrNotFound("Categoria")
            val includeInactive = call.request.queryParameters["includeInactive"] == "true" && call.user.role == Role.ADMIN
            call.respond(io { catalog.products(id, includeInactive) })
        }
        get("/products/{id}") {
            call.respond(io { catalog.product(call.parameters["id"].toUuidOrNotFound("Produto")) })
        }
        get("/products/{id}/versions") {
            val id = call.parameters["id"].toUuidOrNotFound("Produto")
            call.respond(io { catalog.versions(id, call.user) })
        }
    }
    // Publicador também cadastra produto (ao adicionar arquivo numa categoria); editar/desativar segue só com o Admin.
    authorized(Role.ADMIN, Role.PUBLISHER) {
        post("/products") {
            val req = call.receive<SaveProductRequest>().let { if (call.user.role == Role.ADMIN) it else it.copy(active = true) }
            call.respond(HttpStatusCode.Created, io { catalog.createProduct(req) })
        }
    }
    authorized(Role.ADMIN) {
        post("/categories") {
            val req = call.receive<SaveCategoryRequest>()
            call.respond(HttpStatusCode.Created, io { catalog.createCategory(req) })
        }
        put("/categories/{id}") {
            val id = call.parameters["id"].toUuidOrNotFound("Categoria")
            val req = call.receive<SaveCategoryRequest>()
            call.respond(io { catalog.updateCategory(id, req) })
        }
        put("/products/{id}") {
            val id = call.parameters["id"].toUuidOrNotFound("Produto")
            val req = call.receive<SaveProductRequest>()
            call.respond(io { catalog.updateProduct(id, req) })
        }
    }
}
