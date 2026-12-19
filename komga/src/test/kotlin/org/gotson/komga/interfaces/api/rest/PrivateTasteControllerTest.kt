package org.gotson.komga.interfaces.api.rest

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.gotson.komga.domain.model.KomgaUser
import org.gotson.komga.domain.model.UserRoles
import org.gotson.komga.infrastructure.security.KomgaPrincipal
import org.gotson.komga.interfaces.api.ContentRestrictionChecker
import org.gotson.komga.interfaces.api.persistence.BookDtoRepository
import org.gotson.komga.interfaces.api.rest.dto.BookDto

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.nio.file.Files
import java.nio.file.Path

class PrivateTasteControllerTest {
  @TempDir
  lateinit var dir: Path
  private val mapper = jacksonObjectMapper()
  private val owner = KomgaPrincipal(KomgaUser("owner@example.org", "test", id = "owner"))
  private val otherAdmin = KomgaPrincipal(KomgaUser("admin@example.org", "test", roles = setOf(UserRoles.ADMIN), id = "other"))
  private val repository = mockk<BookDtoRepository>()
  private val checker = mockk<ContentRestrictionChecker>()

  @Test
  fun `no other account can see hints or recommendations even as admin`() {
    val controller = controller()
    assertThat(catchThrowableOfType(ResponseStatusException::class.java) { controller.getBookTaste(otherAdmin, "visible") }.statusCode)
      .isEqualTo(HttpStatus.NOT_FOUND)
    assertThat(catchThrowableOfType(ResponseStatusException::class.java) { controller.getRecommendations(otherAdmin, 0, 12) }.statusCode)
      .isEqualTo(HttpStatus.NOT_FOUND)
    verify(exactly = 0) { repository.findByIdOrNull(any(), "other") }
  }

  @Test
  fun `owner gets private hints only for visible books`() {
    val controller = controller()
    readable("visible")
    readable("restricted", denied = true)

    val response = controller.getBookTaste(owner, "visible")
    assertThat(response.headers.getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store")
    assertThat(response.body).isEqualTo(BookTasteDto(TasteDecision.GOOD, preferredTags = listOf("watercolor"), dislikedTags = listOf("cliffhanger")))
    assertThat(catchThrowableOfType(ResponseStatusException::class.java) { controller.getBookTaste(owner, "restricted") }.statusCode)
      .isEqualTo(HttpStatus.NOT_FOUND)

    val result = controller.getRecommendations(owner, 0, 1)
    assertThat(result.body?.content?.map { it.id }).containsExactly("visible")
    assertThat(result.body?.totalElements).isEqualTo(1)
  }

  @Test
  fun `feature defaults to disabled and invalid data fails closed`() {
    val file = dir.resolve("broken.json")
    Files.writeString(file, "{")
    assertThat(PrivateTasteSnapshot(mapper, "", file.toString()).forUser("owner")).isNull()
    assertThat(PrivateTasteSnapshot(mapper, "owner", file.toString()).forUser("owner")).isNull()
  }

  private fun controller(): PrivateTasteController {
    val good = BookTasteDto(TasteDecision.GOOD, preferredTags = listOf("watercolor"), dislikedTags = listOf("cliffhanger"))
    val file = dir.resolve("snapshot.json")
    mapper.writeValue(file.toFile(), TasteSnapshot(mapOf("visible" to good, "restricted" to good), listOf("restricted", "visible", "visible")))
    return PrivateTasteController(PrivateTasteSnapshot(mapper, "owner", file.toString()), repository, checker)
  }

  private fun readable(id: String, denied: Boolean = false) {
    val raw = mockk<BookDto>()
    val restricted = mockk<BookDto>()
    every { raw.deleted } returns false
    every { raw.url } returns "/fixture/path/book.cbz"
    every { restricted.id } returns id
    every { restricted.readProgress } returns null
    every { raw.copy(url = any()) } returns restricted
    every { repository.findByIdOrNull(id, "owner") } returns raw
    every { checker.checkContentRestriction(owner.user, raw) } answers {
      if (denied) throw ResponseStatusException(HttpStatus.FORBIDDEN)
    }
  }
}
