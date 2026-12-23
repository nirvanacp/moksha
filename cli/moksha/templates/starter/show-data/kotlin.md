In `MainActivity.kt`, add a value to the class and show it in `Screen` with `Label(title)`.

```kotlin
private var title by mutableStateOf("")
```

Then add this in `onCreate`, just before `client.failure.collect`.

```kotlin
launch {
    val query = computer.nirvana.moksha.contracts.Query("main", "page", emptyMap(), "memory",
        listOf("title", "body", "link", "linkLabel"), "memory")
    client.observe(query, computer.nirvana.moksha.contracts.Bounds(0, 1)) { Bindings.Row_page(it) }.use { page ->
        page.states.collect { if (it is FeedState.Rows) title = it.items.firstOrNull()?.value?.field_title.orEmpty() }
    }
}
```
