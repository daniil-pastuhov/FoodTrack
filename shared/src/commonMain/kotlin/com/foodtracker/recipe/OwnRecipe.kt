package com.foodtracker.recipe

import kotlinx.serialization.json.jsonObject

/*
 * The person's own recipes (owner's decisions 2026-12-05): typed or pasted into "Your own recipe",
 * kept on this device only as a saved row like any other ([RecipeSource.OWN], the text in
 * [Recipe.own]); never sent anywhere. "Ingredients found" is worked out from the text by
 * [findOwnIngredients], a deterministic rule (no model); where the phone's own model writes the
 * recipe language, "Tidy into ingredients and steps" asks it to restructure the text, extraction
 * only ([buildOwnTidyPrompt], [parseOwnTidyReply]). One rule on both platforms; the shared test
 * table is shared/src/androidHostTest/fixtures/recipes_home.json. iOS twin: `OwnRecipeText`, `IngredientFinder` in iosApp/FoodTracker/Recipe/RecipeLibrary.swift.
 */

/** The name field takes at most this many Unicode code points. */
const val OWN_RECIPE_NAME_MAX = 80

/** The recipe's text takes at most this many Unicode code points. */
const val OWN_RECIPE_TEXT_MAX = 10_000

/** "Ingredients found" holds at most this many names... */
const val OWN_INGREDIENTS_MAX = 40

/** ...of at most this many code points each. */
const val OWN_INGREDIENT_NAME_MAX = 40

/** Tidy is asked only for a text up to this long: the phone's model reads under 4,000 tokens. */
const val OWN_TIDY_TEXT_MAX = 4_000

/** Headings that start an ingredient list, folded ([foldName]), in the app languages. */
private val INGREDIENT_HEADINGS = setOf(
    "ingredients", "ingredient", "you will need", "you need", "what you need",
    "ingredienser", "ingrediensene", "du trenger", "du behover", "du skal bruge",
    "ингредиенты", "ингредиенты продукты", "продукты", "состав", "вам понадобится", "понадобится",
    "ingredientes", "necesitas",
    "zutaten", "sie brauchen", "du brauchst",
    "ingredients", "il vous faut", "ingredient"
)

/** Headings that end it: the method, in the app languages. */
private val METHOD_HEADINGS = setOf(
    "method", "methods", "steps", "instructions", "directions", "preparation", "how to make it", "how to make",
    "fremgangsmate", "slik gjor du", "framgangsmate", "gor sa har", "tillagning", "instruktioner",
    "fremgangsmade", "sadan gor du", "tilberedning", "приготовление", "способ приготовления", "как приготовить", "шаги",
    "preparacion", "elaboracion", "instrucciones", "pasos", "modo de preparacion",
    "zubereitung", "anleitung", "schritte", "so geht s", "so gehts",
    "etapes", "instructions", "deroulement", "realisation", "recette"
)

/** Units an amount is written with, folded, in the app languages: left out of a found name. */
private val UNIT_WORDS = setOf(
    "g", "gr", "gram", "grams", "gramme", "grammes", "kg", "mg", "ml", "cl", "dl", "l", "liter", "liters", "litre", "litres",
    "oz", "lb", "lbs", "pound", "pounds", "cup", "cups", "tbsp", "tbs", "tsp", "tablespoon", "tablespoons", "teaspoon", "teaspoons",
    "pinch", "pinches", "clove", "cloves", "can", "cans", "tin", "tins", "slice", "slices", "piece", "pieces", "handful", "handfuls",
    "bunch", "bunches", "pack", "packs", "packet", "packets", "jar", "jars", "sprig", "sprigs", "stick", "sticks", "dash", "x",
    "stk", "stykk", "ss", "ts", "spsk", "tsk", "msk", "krm", "st", "fedd", "fed", "boks", "pakke", "pakker", "neve", "klype", "skive", "skiver",
    "nypa", "klyfta", "klyftor", "burk", "burkar", "pase", "dase", "daser", "knivspids",
    "г", "гр", "кг", "мл", "л", "ст", "стл", "чл", "шт", "штук", "штуки", "щепотка", "зубчик", "зубчика", "зубчиков", "стакан", "стакана", "банка", "пучок", "ложка", "ложки",
    "cucharada", "cucharadas", "cucharadita", "cucharaditas", "taza", "tazas", "pizca", "diente", "dientes", "lata", "latas", "rodaja", "puñado", "punado",
    "el", "tl", "prise", "zehe", "zehen", "stuck", "bund", "dose", "dosen", "tasse", "tassen", "becher", "pck", "packung", "scheibe", "scheiben",
    "cas", "cac", "cuillere", "cuilleres", "gousse", "gousses", "pincee", "tranche", "tranches", "boite", "sachet", "verre", "botte"
)

/** Words joining an amount to its food ("a cup of rice", "200 g de farine"): dropped right after one. */
private val AMOUNT_LINKS = setOf("of", "de", "d", "af", "av")

private val BULLETS = "-–—•*·▪●○◦►✓✔"
private val FRACTIONS = "½¼¾⅓⅔⅛⅜⅝⅞"

/** "1.", "2)", "Step 3": a numbered step, never an ingredient. */
private val STEP_NUMBER = Regex("^(\\d{1,2}\\s*[.)]\\s+\\S|step\\s*\\d|шаг\\s*\\d|paso\\s*\\d|schritt\\s*\\d|etape\\s*\\d|steg\\s*\\d|trinn\\s*\\d|trin\\s*\\d)", RegexOption.IGNORE_CASE)

private fun startsWithAmount(line: String): Boolean = line.firstOrNull()?.let { it.isDigit() || it in FRACTIONS } == true
private fun startsWithBullet(line: String): Boolean = line.firstOrNull()?.let { it in BULLETS } == true

/** A line that is a heading of one of [headings], with what follows its colon (if anything). */
private fun headingOf(line: String, headings: Set<String>): String? {
    val colon = line.indexOf(':')
    val head = if (colon >= 0) line.substring(0, colon) else line
    if (foldName(head) !in headings) return null
    return if (colon >= 0) line.substring(colon + 1).trim() else ""
}

/**
 * The ingredient names in the person's text, for "Ingredients found". Deterministic and modest;
 * it may find nothing, and never fails on any input:
 * 1. Lines after an ingredients heading ("Ingredients", "Zutaten", "Ингредиенты"...), up to a
 *    method heading ("Method", "Zubereitung"...) or the first numbered step; a heading's own line
 *    after its colon counts too ("Ingredients: leeks, cream").
 * 2. Without a heading: every line that starts with an amount or a bullet, never a numbered step.
 * 3. Without either: the first block of short lines (before a blank line), when it has two or more.
 * Each line is then cut at commas and semicolons as the shopping list tidies names
 * ([tidyShoppingNames]: a preparation note ends it), and amounts, units ([UNIT_WORDS]) and
 * parentheses are taken off each name. A "name" of more than six words is a sentence and dropped.
 * Each name once ([foldName]), at most [OWN_INGREDIENTS_MAX], each cut to [OWN_INGREDIENT_NAME_MAX]
 * code points.
 */
fun findOwnIngredients(text: String): List<String> = runCatching { findIngredients(cutCodePoints(text, OWN_RECIPE_TEXT_MAX)) }.getOrDefault(emptyList())

/**
 * The lines of the person's text that hold its ingredients, whole as written (amounts, parentheses
 * and preparation notes included): what [findOwnIngredients] takes its names from, and what an
 * edited import's allergens are matched against beside them ([importAllergenMatches]), since a name
 * leaves some of the line out. Never fails.
 */
fun ownIngredientLines(text: String): List<String> = runCatching { ingredientLines(cutCodePoints(text, OWN_RECIPE_TEXT_MAX)) }.getOrDefault(emptyList())

private fun ingredientLines(text: String): List<String> {
    // One line break whatever wrote the text: Windows' CRLF and old Macs' CR are one, so a pasted
    // text splits the same on every platform (iOS reads CR LF as one character).
    // Control characters (a NUL, an escape...) are never part of a name: dropped, line breaks and
    // tabs kept.
    val lines = text.filter { !it.isISOControl() || it == '\n' || it == '\r' || it == '\t' }
        .replace("\r\n", "\n").replace('\r', '\n').split('\n').map { it.trim() }
    val candidates = mutableListOf<String>()
    // 1. A heading.
    val start = lines.indexOfFirst { headingOf(it, INGREDIENT_HEADINGS) != null }
    if (start >= 0) {
        headingOf(lines[start], INGREDIENT_HEADINGS)?.takeIf { it.isNotEmpty() }?.let { candidates += it }
        for (line in lines.drop(start + 1)) {
            if (headingOf(line, METHOD_HEADINGS) != null || STEP_NUMBER.containsMatchIn(line)) break
            if (line.isNotEmpty()) candidates += line
        }
    }
    // 2. Lines that start with an amount or a bullet.
    if (candidates.isEmpty()) {
        candidates += lines.filter { (startsWithAmount(it) || startsWithBullet(it)) && !STEP_NUMBER.containsMatchIn(it) }
    }
    // 3. The leading block of short lines.
    if (candidates.isEmpty()) {
        val block = lines.dropWhile { it.isEmpty() }.takeWhile { it.isNotEmpty() }
        if (block.size >= 2 && block.all { it.length <= 50 && !it.endsWith('.') }) candidates += block.drop(if (block.size > 2 && headingLike(block.first())) 1 else 0)
    }
    return candidates
}

private fun findIngredients(text: String): List<String> {
    val out = LinkedHashMap<String, String>()
    for (line in ingredientLines(text).filterNot(::isSentence)) {
        val body = line.trimStart { it in BULLETS || it.isWhitespace() }
        for (part in body.split(';')) {
            for (entry in tidyShoppingNames(stripAmount(part))) {
                val name = cleanFoundName(entry) ?: continue
                out.putIfAbsent(foldName(name), name)
                if (out.size >= OWN_INGREDIENTS_MAX) return out.values.toList()
            }
        }
    }
    return out.values.toList()
}

/** A line of method rather than an ingredient: three words or more ending like a sentence. */
private fun isSentence(line: String): Boolean =
    (line.endsWith('.') || line.endsWith('!')) && line.split(Regex("\\s+")).count { it.isNotEmpty() } >= 3

/** A first line that reads as a title rather than an ingredient: it ends with a colon. */
private fun headingLike(line: String): Boolean = line.endsWith(':')

/** [part] without its leading amount ("200 g", "1 1/2 cups of", "2 x", "½") and units. */
private fun stripAmount(part: String): String {
    var words = part.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    var stripped = false
    while (words.isNotEmpty()) {
        val word = words.first()
        val folded = foldName(word).replace(" ", "")
        val isAmount = word.all { it.isDigit() || it in FRACTIONS || it in ".,/-–x×" } && word.any { it.isDigit() || it in FRACTIONS }
        val amountWithUnit = Regex("^[\\d$FRACTIONS.,/]+").find(word)?.let { m -> foldName(word.substring(m.value.length)).replace(" ", "") in UNIT_WORDS } == true
        when {
            isAmount || amountWithUnit -> { words = words.drop(1); stripped = true }
            stripped && (folded in UNIT_WORDS || folded in AMOUNT_LINKS) -> words = words.drop(1)
            else -> break
        }
    }
    return words.joinToString(" ")
}

/** A found entry made a name: parentheses, a trailing amount and leftover units off, at most six
 *  words and [OWN_INGREDIENT_NAME_MAX] code points; null when nothing food-like is left. */
private fun cleanFoundName(entry: String): String? {
    var name = entry.replace(Regex("\\([^)]*\\)"), " ").replace(Regex("\\[[^\\]]*\\]"), " ")
    name = stripAmount(name)
    // French and Italian elision after an amount: "2 cuillères d'huile", "1 gousse d'ail".
    name = withoutElision(name)
    // A trailing amount: "Leeks 2", "Flour 200 g".
    name = name.replace(Regex("\\s+[\\d$FRACTIONS][\\d$FRACTIONS.,/\\s]*\\s*\\p{L}{0,12}\\.?$")) { m ->
        val unit = foldName(m.value.trim().trimStart { it.isDigit() || it in FRACTIONS || it in ".,/ " })
        if (unit.isEmpty() || unit in UNIT_WORDS) "" else m.value
    }
    name = name.trim().trim('-', '–', '—', ':', '.', ',', '*', '•').trim().replace(Regex("\\s+"), " ")
    if (name.isEmpty() || name.none { it.isLetter() }) return null
    val words = name.split(' ')
    if (words.size > 6) return null
    if (foldName(name) in INGREDIENT_HEADINGS || foldName(name) in METHOD_HEADINGS || foldName(name) in UNIT_WORDS) return null
    return cutCodePoints(name, OWN_INGREDIENT_NAME_MAX).trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}

/** [name] without a leading elided "d'" or "l'" (straight or curly apostrophe). */
private fun withoutElision(name: String): String {
    val trimmed = name.trimStart()
    return if (trimmed.length > 2 && trimmed[0] in "dDlL" && trimmed[1] in "'’") trimmed.substring(2).trimStart() else name
}

/** A name typed into "Add": trimmed, spaces made one, cut to [OWN_INGREDIENT_NAME_MAX] code points;
 *  null when empty. */
fun cleanOwnIngredient(raw: String): String? =
    cutCodePoints(raw.trim().replace(Regex("\\s+"), " "), OWN_INGREDIENT_NAME_MAX).trim().ifEmpty { null }

/**
 * The person's changes to "Ingredients found", kept while the text changes: [removed] names never
 * come back from the text (only typed again with Add), [added] ones stay whatever the text says.
 */
data class OwnIngredientEdits(val removed: List<String> = emptyList(), val added: List<String> = emptyList()) {
    /** "Ingredients found" for [text]: what [findOwnIngredients] finds, without [removed], then [added];
     *  each once, at most [OWN_INGREDIENTS_MAX]. */
    fun ingredients(text: String): List<String> = ingredients(findOwnIngredients(text))

    /** The same from names already found. */
    fun ingredients(found: List<String>): List<String> {
        val gone = removed.mapTo(HashSet(), ::foldName)
        return (found.filter { foldName(it) !in gone } + added).distinctBy(::foldName).take(OWN_INGREDIENTS_MAX)
    }

    /** A chip tapped away: an added name simply goes; a found one is remembered as removed. */
    fun remove(name: String): OwnIngredientEdits {
        val key = foldName(name)
        val wasAdded = added.any { foldName(it) == key }
        return OwnIngredientEdits(
            removed = if (wasAdded || removed.any { foldName(it) == key }) removed else removed + name,
            added = added.filterNot { foldName(it) == key }
        )
    }

    /** A name typed with Add ([cleanOwnIngredient]): no longer removed, and kept unless it is
     *  among [found] already. */
    fun add(raw: String, found: List<String>): OwnIngredientEdits {
        val name = cleanOwnIngredient(raw) ?: return this
        val key = foldName(name)
        if (key.isEmpty()) return this
        val inFound = found.any { foldName(it) == key }
        val inAdded = added.any { foldName(it) == key }
        return OwnIngredientEdits(
            removed = removed.filterNot { foldName(it) == key },
            added = if (inFound || inAdded) added else added + name
        )
    }
}

/** Save is on with a name and some text. */
fun canSaveOwnRecipe(name: String, text: String): Boolean = name.isNotBlank() && text.isNotBlank()

/**
 * The person's own recipe as it is saved: [name] (cut to [OWN_RECIPE_NAME_MAX]), [meal] (one of
 * [RECIPE_MEAL_CHOICES] or none), the [text] as written (cut to [OWN_RECIPE_TEXT_MAX]) and "Ingredients
 * found" with [edits]. With [tidied] ([parseOwnTidyReply], for this very text) its ingredients,
 * steps, time and servings come along and [OwnRecipeText.tidied] is set; the text stays the source
 * of truth either way.
 */
fun ownRecipeOf(name: String, meal: RecipeMealType?, text: String, edits: OwnIngredientEdits, tidied: Recipe? = null): Recipe {
    val kept = cutCodePoints(text.trim(), OWN_RECIPE_TEXT_MAX)
    val own = OwnRecipeText(kept, edits.ingredients(kept), edits.removed, edits.added, tidied = tidied != null)
    val title = cutCodePoints(name.trim().replace(Regex("\\s+"), " "), OWN_RECIPE_NAME_MAX)
    val mealKept = meal?.takeIf { it != RecipeMealType.ANY }
    return if (tidied != null) {
        tidied.copy(title = title, meal = mealKept, source = RecipeSource.OWN, own = own, pastDate = emptyList(), requestId = null, picture = null, stepPictures = emptyList(), photos = emptyList())
    } else {
        Recipe(title = title, servings = 0, source = RecipeSource.OWN, meal = mealKept, own = own)
    }
}

/**
 * The phone's model's instructions for "Tidy into ingredients and steps": extraction only. It may
 * never add, drop or change an ingredient, an amount or a step, and writes in the text's own
 * language. English, as the model follows English instructions best; nothing in it is shown.
 */
fun buildOwnTidyPrompt(text: String): String = buildString {
    append("Below, between <<< and >>>, is a recipe a person wrote themselves. Restructure it into JSON.\n")
    append("This is extraction only:\n")
    append("- Copy every ingredient with its amount exactly as written. Never add, drop or change an ingredient or an amount.\n")
    append("- Copy every step in the order written, split into short steps where the text runs them together. Never add, drop or change a step.\n")
    append("- Keep the language of the text: every value in the same language as the text, word for word where you can.\n")
    append("- Set minutes and servings only when the text says them, else 0. Leave tip empty unless the text has one.\n")
    append("Reply with JSON only, no other text, in exactly this shape:\n")
    append("""{"minutes":0,"servings":0,"ingredients":[{"amount":"","name":""}],"steps":[""],"tip":""}""")
    append("\n<<<\n")
    append(cutCodePoints(text.trim(), OWN_TIDY_TEXT_MAX))
    append("\n>>>")
}

/**
 * Reads the model's reply to [buildOwnTidyPrompt] as the recipe's structure, or null when it isn't
 * one or isn't faithful to [text]: no ingredients or steps; an ingredient name whose words aren't
 * in the text ([wordsMatch]: invented or translated); an amount whose numbers aren't in the text;
 * a step of which fewer than half the words of three letters or more are in the text. Its title,
 * meal and own text are set by [ownRecipeOf].
 */
fun parseOwnTidyReply(reply: String, text: String): Recipe? = runCatching {
    val start = reply.indexOf('{')
    val end = reply.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val parsed = RecipeJson.parseToJsonElement(reply.substring(start, end + 1)).jsonObject
    val recipe = RecipeJson.decodeFromJsonElement(Recipe.serializer(), kotlinx.serialization.json.JsonObject(parsed + ("title" to kotlinx.serialization.json.JsonPrimitive("-"))))
    val textWords = nameWords(text).toSet()
    val textNumbers = Regex("\\d+").findAll(text).map { it.value }.toSet()
    fun inText(word: String) = textWords.any { wordsMatch(word, it) }
    val ingredients = recipe.ingredients.map { RecipeIngredient(amount = it.amount.trim(), name = it.name.trim()) }.filter { it.name.isNotEmpty() }
    val steps = recipe.steps.map { it.trim() }.filter { it.isNotEmpty() }
    if (ingredients.isEmpty() || steps.isEmpty()) return null
    for (ingredient in ingredients) {
        val words = nameWords(ingredient.name)
        if (words.isEmpty() || !words.all(::inText)) return null
        if (Regex("\\d+").findAll(ingredient.amount).any { it.value !in textNumbers }) return null
    }
    for (step in steps) {
        val words = nameWords(step).filter { it.length >= 3 }
        if (words.isNotEmpty() && words.count(::inText) * 2 < words.size) return null
    }
    Recipe(
        title = "",
        minutes = recipe.minutes.coerceIn(0, 24 * 60),
        servings = recipe.servings.takeIf { it in MIN_RECIPE_SERVINGS..MAX_RECIPE_SERVINGS } ?: 0,
        ingredients = ingredients,
        steps = steps,
        tip = recipe.tip?.trim()?.takeIf { it.isNotEmpty() },
        source = RecipeSource.OWN
    )
}.getOrNull()
