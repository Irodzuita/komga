package org.gotson.komga.interfaces.api.rest

import com.fasterxml.jackson.databind.ObjectMapper
import org.gotson.komga.infrastructure.security.KomgaPrincipal
import org.gotson.komga.interfaces.api.ContentRestrictionChecker
import org.gotson.komga.interfaces.api.persistence.BookDtoRepository
import org.gotson.komga.interfaces.api.rest.dto.BookDto
import org.gotson.komga.interfaces.api.rest.dto.restrictUrl
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

enum class TasteDecision { GOOD, BAD, UNSURE }

data class BookTasteDto(
  val decision: TasteDecision,
  val matchPercent: Int? = null,
  val preferredTags: List<String> = emptyList(),
  val dislikedTags: List<String> = emptyList(),
)

data class TasteSnapshot(
  val books: Map<String, BookTasteDto>,
  val recommendedBookIds: List<String>,
)

@Component
class PrivateTasteSnapshot(
  private val mapper: ObjectMapper,
  @param:Value("\${komga.private-taste.owner-id:}") private val ownerId: String,
  @param:Value("\${komga.private-taste.snapshot:}") private val snapshotPath: String,
) {
  private data class Stamp(val modified: FileTime, val size: Long, val key: Any?)
  private var loaded: Pair<Stamp, TasteSnapshot?>? = null

  @Synchronized
  fun forUser(userId: String): TasteSnapshot? {
    if (ownerId.isBlank() || userId != ownerId || snapshotPath.isBlank()) return null
    val path = try {
      Path.of(snapshotPath)
    } catch (_: InvalidPathException) {
      return null
    }
    val attrs = try {
      Files.readAttributes(path, BasicFileAttributes::class.java)
    } catch (_: IOException) {
      loaded = null
      return null
    }
    if (!attrs.isRegularFile || attrs.size() !in 1..(16L * 1024 * 1024)) return null
    val stamp = Stamp(attrs.lastModifiedTime(), attrs.size(), attrs.fileKey())
    loaded?.takeIf { it.first == stamp }?.let { return it.second }
    val snapshot = try {
      Files.newInputStream(path).use { mapper.readValue(it, TasteSnapshot::class.java) }
    } catch (_: IOException) {
      null
    }
    loaded = stamp to snapshot
    return snapshot
  }
}

@RestController
@RequestMapping("/api/v1/taste")
class PrivateTasteController(
  private val snapshots: PrivateTasteSnapshot,
  private val books: BookDtoRepository,
  private val contentRestrictions: ContentRestrictionChecker,
) {
  @GetMapping("/books/{bookId}")
  fun getBookTaste(
    @AuthenticationPrincipal principal: KomgaPrincipal,
    @PathVariable bookId: String,
  ): ResponseEntity<BookTasteDto> {
    val hint = snapshot(principal).books[bookId] ?: notFound()
    if (visibleBook(principal, bookId) == null) notFound()
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(hint)
  }

  @GetMapping("/recommendations")
  fun getRecommendations(
    @AuthenticationPrincipal principal: KomgaPrincipal,
    @RequestParam(defaultValue = "0") page: Int,
    @RequestParam(defaultValue = "24") size: Int,
  ): ResponseEntity<Page<BookDto>> {
    val data = snapshot(principal)
    val pageable = PageRequest.of(page.coerceAtLeast(0), size.coerceIn(1, 60))
    val recommendations = data.recommendedBookIds.asSequence()
      .distinct()
      .filter { data.books[it]?.decision == TasteDecision.GOOD }
      .take(120)
      .mapNotNull { visibleBook(principal, it) }
      .filter { it.readProgress?.completed != true }
      .toList()
    val start = pageable.offset.coerceAtMost(recommendations.size.toLong()).toInt()
    val end = (start + pageable.pageSize).coerceAtMost(recommendations.size)
    val result: Page<BookDto> = PageImpl(recommendations.subList(start, end), pageable, recommendations.size.toLong())
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result)
  }

  private fun snapshot(principal: KomgaPrincipal): TasteSnapshot =
    snapshots.forUser(principal.user.id) ?: notFound()

  private fun visibleBook(principal: KomgaPrincipal, bookId: String): BookDto? {
    val book = books.findByIdOrNull(bookId, principal.user.id)?.takeUnless { it.deleted } ?: return null
    try {
      contentRestrictions.checkContentRestriction(principal.user, book)
    } catch (e: ResponseStatusException) {
      if (e.statusCode == HttpStatus.FORBIDDEN || e.statusCode == HttpStatus.NOT_FOUND) return null
      throw e
    }
    return book.restrictUrl(true)
  }

  private fun notFound(): Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND)
}
