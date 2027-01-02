import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.*
import androidx.compose.ui.unit.dp

private fun symbol(name:String,path:String)=ImageVector.Builder(name,24.dp,24.dp,24f,24f).apply {
    addPath(PathParser().parsePathString(path).toNodes(),pathFillType=PathFillType.EvenOdd,fill=SolidColor(Color.Black))
}.build()

val trainIcon=symbol("Train","M7 2H17Q20 2 20 6V16Q20 19 17 19L20 23H17L14 19H10L7 23H4L7 19Q4 19 4 16V6Q4 2 7 2ZM6 6H18V12H6ZM7 14H10V17H7ZM14 14H17V17H14ZM10 3H14V4H10Z")
val bookmarkIcon=symbol("Bookmark","M5 3H19V22L12 17L5 22Z")
val bookmarkOutline=symbol("Bookmark outline","M5 3H19V22L12 17L5 22ZM7 5H17V18L12 14L7 18Z")
val swapIcon=symbol("Reverse","M7 2L1 8H6V18H8V8H13ZM17 22L11 16H16V6H18V16H23Z")
