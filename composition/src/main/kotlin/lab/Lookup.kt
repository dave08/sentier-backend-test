package lab

import opensavvy.sentier.Span

/** A lookup visits representations of the same logical span, never its parent. */
fun interface SpanQuery<T : Any> {
    fun read(span: Span): T?
}

/** Opt in only for trusted, acyclic wrappers. A query can see the wrapped spans. */
interface TransparentSpan : Span {
    fun <T : Any> lookup(query: SpanQuery<T>): T?
}

fun <T : Any> Span.find(query: SpanQuery<T>): T? =
    query.read(this) ?: (this as? TransparentSpan)?.lookup(query)
