package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.PathParser

/**
 * The figures of the year as outlines, so the film can cut them out of paper and zoom through one of them on every platform.
 * Traced from the bundled Geist Black (SIL OFL); `scripts/film/year-digits.py` writes the table again.
 */
internal object YearMapDigits {
    /** [x] and [y] is the middle of the largest circle of radius [r] inside the strokes: the camera passes there. */
    class Digit(val width: Float, val x: Float, val y: Float, val r: Float, private val data: String) {
        /** A new path every time: films drawn on several threads must not share one. */
        fun path(): Path = PathParser().parsePathString(data).toPath()
    }

    const val HEIGHT = 710f

    /** The year in two rows. [pivot] lies inside a stroke and [radius] is how far the next edge is, both in picture units. */
    class Cut(val path: Path, val pivot: Offset, val radius: Float)

    fun cut(year: Int, left: Float, top: Float, width: Float, gap: Float): Cut {
        val rows = year.toString().padStart(4, '0').chunked(2).map { row -> row.map { digits[it - '0'] } }
        // Narrow figures such as 1999 would otherwise grow past the safe area.
        val scale = minOf(width / rows.maxOf { row -> row.sumOf { it.width.toDouble() } }.toFloat(), 0.735f)
        val path = Path().apply { fillType = PathFillType.NonZero }
        var pivot = Offset.Zero
        var radius = 0f
        rows.forEachIndexed { i, row ->
            var x = left
            val y = top + i * (HEIGHT * scale + gap)
            for (digit in row) {
                path.addPath(Path().apply {
                    addPath(digit.path())
                    transform(Matrix().apply { translate(x, y); scale(scale, scale) })
                })
                // The widest stroke of the lower row: it lies near the middle of the picture.
                if (i == 1 && digit.r * scale > radius) { pivot = Offset(x + digit.x * scale, y + digit.y * scale); radius = digit.r * scale }
                x += digit.width * scale
            }
        }
        return Cut(path, pivot, radius)
    }

    private val digits = listOf(
        Digit(713f, 142f, 406f, 99f, "M357 726Q259 726 188 682Q116 637 78 554Q40 471 40 356Q40 241 78 158Q117 74 188 29Q259 -16 357 -16Q455 -16 526 29Q596 74 634 158Q673 241 673 356Q673 470 635 553Q597 636 526 681Q455 726 357 726ZM357 569Q413 569 442 517Q472 465 472 356Q472 141 357 141Q241 141 241 356Q241 465 270 517Q300 569 357 569Z"),
        Digit(492f, 274f, 202f, 113f, "M194 710V282H36V146H98Q170 146 202 114Q234 82 234 0H390V710Z"),
        Digit(676f, 184f, 598f, 111f, "M57 710Q57 608 82 537Q107 466 160 414Q213 363 296 320Q344 295 372 278Q399 260 410 244Q421 227 421 206Q421 177 402 159Q383 141 348 141Q265 141 256 247L56 236Q64 116 140 50Q216 -16 346 -16Q477 -16 549 44Q621 105 621 204Q621 260 602 298Q583 335 543 366Q503 396 440 430Q362 472 326 502Q291 532 288 553H621V710Z"),
        Digit(674f, 508f, 166f, 100f, "M339 726Q198 726 122 662Q45 599 40 485L239 479Q248 569 339 569Q382 569 408 548Q433 526 433 492Q433 454 406 434Q379 413 331 413H262V281H331Q365 281 388 265Q412 249 412 212Q412 181 394 161Q376 141 333 141Q290 141 268 160Q247 179 242 206L46 197Q57 99 132 42Q207 -16 333 -16Q471 -16 542 38Q612 93 612 188Q612 241 580 280Q547 319 488 338Q634 377 634 510Q634 610 556 668Q477 726 339 726Z"),
        Digit(684f, 466f, 508f, 125f, "M368 710V587H20V438L324 0H564V430H644V587H564V710ZM219 430H368V224Z"),
        Digit(701f, 544f, 508f, 98f, "M348 726Q206 726 134 666Q62 607 53 506L250 498Q268 568 348 568Q396 568 422 542Q448 516 448 468Q448 424 421 396Q394 368 348 368Q309 368 284 386Q260 403 250 426H58L109 0H599V157H272L255 288Q281 265 320 250Q358 236 410 236Q485 236 538 266Q591 297 620 350Q648 402 648 468Q648 549 612 607Q575 665 508 696Q440 726 348 726Z"),
        Digit(649f, 148f, 376f, 106f, "M333 726Q184 726 112 636Q40 546 40 389Q40 269 76 178Q112 86 182 35Q252 -16 354 -16Q463 -16 530 36Q596 89 615 182L441 194Q429 166 410 152Q391 137 353 137Q301 137 269 177Q237 217 228 302L227 306Q249 283 286 268Q322 252 375 252Q449 252 504 280Q559 308 589 359Q619 410 619 478Q619 558 583 614Q547 669 483 698Q419 726 333 726ZM330 580Q374 580 400 552Q427 525 427 480Q427 436 401 407Q375 378 332 378Q287 378 260 406Q232 435 232 480Q232 525 259 552Q286 580 330 580Z"),
        Digit(558f, 454f, 106f, 103f, "M155 710Q155 545 214 406Q272 266 363 157H20V0H558V147Q493 219 447 300Q401 380 377 480Q353 580 353 710Z"),
        Digit(704f, 142f, 556f, 103f, "M352 726Q202 726 116 674Q30 621 30 518Q30 448 70 399Q109 350 179 329Q125 310 95 270Q65 231 65 179Q65 90 138 37Q210 -16 352 -16Q495 -16 567 37Q639 90 639 179Q639 232 608 271Q578 310 523 329Q593 350 634 398Q674 447 674 518Q674 621 588 674Q503 726 352 726ZM352 270Q393 270 417 254Q441 239 441 206Q441 176 418 158Q396 140 352 140Q309 140 286 158Q263 176 263 206Q263 239 287 254Q311 270 352 270ZM352 568Q406 568 440 544Q473 521 473 483Q473 443 440 418Q406 394 352 394Q298 394 264 418Q231 443 231 483Q231 521 264 544Q298 568 352 568Z"),
        Digit(656f, 508f, 340f, 107f, "M309 726Q203 726 138 680Q74 633 45 535L227 525Q247 573 309 573Q368 573 396 538Q423 502 428 419V416Q377 476 267 476Q196 476 142 447Q89 418 60 366Q30 314 30 244Q30 164 64 106Q98 48 161 16Q224 -16 309 -16Q616 -16 616 342Q616 532 538 629Q459 726 309 726ZM318 350Q362 350 387 320Q412 291 412 240Q412 187 388 158Q363 130 318 130Q275 130 250 158Q224 187 224 240Q224 291 250 320Q275 350 318 350Z"),    )
}
