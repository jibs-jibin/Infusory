package dev.atlas

import android.app.*
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.*
import android.widget.*
import kotlin.math.*

private val ink = Color.rgb(24,39,59)
private val teal = Color.rgb(0,105,95)

private fun Context.dp(n: Int) = (resources.displayMetrics.density*n).roundToInt()
private fun Context.round(color: Int, radius: Int=12) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}
private fun Context.text(value: String, size: Float) = TextView(this).apply {
    text = value
    textSize = size
    gravity = Gravity.CENTER
    setTextColor(ink)
    typeface = Typeface.DEFAULT_BOLD
}

class MainActivity: Activity() {
    private lateinit var renderer: Renderer
    internal lateinit var board: FrameLayout
    private lateinit var hint: TextView
    private val files = listOf("Bulb","Fiagena","Lungs","Microscope","solarsystem")
    private val names = arrayOf("Bulb","Fiagena","Lungs","Microscope","Solar system")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        renderer = Renderer(assets)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(227,234,238))
            setOnApplyWindowInsetsListener { v,i ->
                v.setPadding(i.systemWindowInsetLeft,i.systemWindowInsetTop,i.systemWindowInsetRight,i.systemWindowInsetBottom)
                i
            }
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14),0,dp(12),0)
        }
        bar.addView(text("Atlas 3D",21f).apply { gravity=Gravity.CENTER_VERTICAL },LinearLayout.LayoutParams(0,-1,1f))
        bar.addView(text("＋  Add model",15f).apply {
            background = round(teal,22)
            setTextColor(Color.WHITE)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("Add model").setItems(names) { _,i ->
                    add(files[i]+".glb",names[i])
                }.show()
            }
        },dp(134),dp(42))
        root.isMotionEventSplittingEnabled = false
        root.addView(bar,-1,dp(56))
        board = FrameLayout(this).apply { isMotionEventSplittingEnabled = false }
        root.addView(board,LinearLayout.LayoutParams(-1,0,1f))
        hint = text("Add a model to explore it\n\nDrag to move  ·  Pinch to resize\nTap  ↻  to rotate and zoom",16f).apply {
            setLineSpacing(dp(5).toFloat(),1f)
        }
        board.addView(hint,-1,-1)
        board.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
            for (i in 1 until board.childCount) (board.getChildAt(i) as Card).constrain()
        }
        setContentView(root)
    }

    internal fun add(file: String,name: String) {
        hint.visibility = View.GONE
        val columns = if (board.width>board.height) 3 else 2
        val rows = 6/columns
        val w = board.width/columns
        val h = board.height/rows
        val side = min(w,h-dp(40)).minus(dp(8)).coerceAtLeast(dp(138))
        val slot = (0..5).minBy { k ->
            (1 until board.childCount).count {
                val v = board.getChildAt(it)
                abs(v.x+v.width/2-(k%columns+.5f)*w)<w/2 && abs(v.y+v.height/2-(k/columns+.5f)*h)<h/2
            }
        }
        val card = Card(this,file,name,renderer) {
            board.removeView(it)
            if (board.childCount==1) hint.visibility = View.VISIBLE
        }
        board.addView(card,side,side+dp(40))
        card.x = (slot%columns+.5f)*w-side/2
        card.y = (slot/columns+.5f)*h-(side+dp(40))/2
        card.constrain()
    }

    override fun onDestroy() {
        board.removeAllViews()
        renderer.shutdown()
        super.onDestroy()
    }
}

internal class Card(ctx: Context, file: String, name: String, val renderer: Renderer,
                   remove: (Card)->Unit): FrameLayout(ctx), TextureView.SurfaceTextureListener {
    private val fileName = file
    private val barHeight = ctx.dp(40)
    private val labels = Labels(ctx)
    private val status = ctx.text("Loading…",13f)
    private var target: Target? = null
    var pose = Pose()
        private set
    private var interact = false
    private val texture = TextureView(ctx)
    private val stage = FrameLayout(ctx)
    private var lastX = 0f
    private var lastY = 0f
    private var span = 0f
    private var side = 0f
    private var centerX = 0f
    private var centerY = 0f

    init {
        isMotionEventSplittingEnabled = false
        elevation = ctx.dp(2).toFloat()
        background = ctx.round(Color.WHITE)
        clipToOutline = true
        texture.surfaceTextureListener = this
        texture.isOpaque = false
        stage.addView(texture,-1,-1)
        stage.addView(labels,-1,-1)
        stage.addView(status,-1,-1)
        stage.contentDescription = name
        stage.setOnTouchListener { _,event -> gesture(event) }
        addView(stage,LayoutParams(-1,-1).apply { bottomMargin = barHeight })
        val bar = LinearLayout(ctx)
        fun control(symbol: String, desc: String, action: (TextView)->Unit) {
            val button = ctx.text(symbol,if (symbol=="Aa") 16f else 23f)
            button.contentDescription = desc+" • "+name
            button.setOnClickListener { bringToFront(); action(button) }
            bar.addView(button,LinearLayout.LayoutParams(0,-1,1f))
        }
        control("↻","Rotate and zoom") {
            interact = !interact
            it.active(interact)
            it.text = if (interact) "↔" else "↻"
            it.contentDescription = (if (interact) "Move and resize" else "Rotate and zoom")+" • "+name
        }
        control("Aa","Part labels") {
            labels.enabledLabels = !labels.enabledLabels
            labels.invalidate()
            it.active(labels.enabledLabels)
        }
        control("×","Close") { remove(this) }
        addView(bar,LayoutParams(-1,barHeight,Gravity.BOTTOM))
    }

    private fun TextView.active(on: Boolean) {
        isSelected = on
        setBackgroundColor(if (on) teal else Color.WHITE)
        setTextColor(if (on) Color.WHITE else ink)
    }

    fun constrain() {
        val board = parent as? View ?: return
        val p = layoutParams
        val maxSide = min(board.width,board.height-barHeight).coerceAtLeast(1)
        if (p.width>maxSide) {
            p.width = maxSide
            p.height = maxSide+barHeight
            layoutParams = p
        }
        x = x.coerceIn(0f,(board.width-p.width).coerceAtLeast(0).toFloat())
        y = y.coerceIn(0f,(board.height-p.height).coerceAtLeast(0).toFloat())
    }

    private fun gesture(e: MotionEvent): Boolean {
        val count = e.pointerCount
        val distance = if (count==2) hypot(e.getX(1)-e.x,e.getY(1)-e.y) else 0f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> bringToFront()
            MotionEvent.ACTION_POINTER_DOWN -> {
                span = distance
                side = width.toFloat()
                centerX = x+width/2f
                centerY = y+height/2f
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val i = if (e.actionIndex==0) 1 else 0
                lastX = e.rawX-e.x+e.getX(i)
                lastY = e.rawY-e.y+e.getY(i)
                span = 0f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (count==1) {
                    val dx = e.rawX-lastX
                    val dy = e.rawY-lastY
                    if (interact) {
                        update(pose.copy(yaw=pose.yaw+180*dx/width,pitch=pose.pitch+180*dy/width))
                    } else {
                        x += dx
                        y += dy
                        constrain()
                    }
                } else if (count==2) {
                    if (span>1 && distance>1) {
                        val ratio = distance/span
                        if (interact) update(pose.copy(zoom=(pose.zoom*ratio).coerceIn(.25f,6f)))
                        else {
                            val board = parent as View
                            val limit = min(board.width,board.height-barHeight).coerceAtLeast(1)
                            side = (side*ratio).coerceIn(min(context.dp(138),limit).toFloat(),limit.toFloat())
                            val size = side.roundToInt()
                            layoutParams = layoutParams.apply { width=size; height=size+barHeight }
                            x = centerX-size/2f
                            y = centerY-(size+barHeight)/2f
                            constrain()
                        }
                    }
                    span = distance
                }
            }
        }
        lastX = e.rawX
        lastY = e.rawY
        return true
    }

    private fun update(next: Pose) {
        pose = next
        target?.let { it.pose = next; renderer.request(it) }
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture,w: Int,h: Int) {
        val t = Target(s,fileName) {
            if (it==null) status.text = "Couldn’t load model"
            else {
                status.visibility = GONE
                labels.frame = it
                if (labels.enabledLabels) labels.invalidate()
            }
        }
        target = t
        t.pose = pose
        renderer.open(t)
    }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture,w: Int,h: Int) { target?.let(renderer::request) }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        target?.let(renderer::close)
        target = null
        return false
    }
}

private class Labels(ctx: Context): View(ctx) {
    var enabledLabels = false
    var frame: Frame? = null
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        strokeWidth = ctx.dp(1).toFloat()
    }
    override fun onDraw(c: Canvas) {
        val f = frame ?: return
        if (!enabledLabels) return
        val anchors = f.anchors.map {
            val p = point(f.matrix,it.world)
            Triple(it.text,(1+p[0])*width/2,(1-p[1])*height/2)
        }.filter { it.second in 0f..width.toFloat() && it.third in 0f..height.toFloat() }.sortedBy { it.second }
        val pad = context.dp(2).toFloat()
        val maxWidth = width*.46f
        for (right in listOf(false,true)) {
            val group = anchors.filterIndexed { i,_ -> (i>=anchors.size/2)==right }.sortedBy { it.third }
            if (group.isEmpty()) continue
            val row = min(context.dp(21).toFloat(),height.toFloat()/group.size)
            var next = 0f
            group.forEachIndexed { i,(text,x,y) ->
                val top = (y-row/2).coerceIn(next,max(next,height-row*(group.size-i)))
                next = top+row
                pen.textSize = min(row*.62f,width*.052f)
                val w = min(maxWidth,pen.measureText(text)+pad*2)
                val left = if (right) width-w-pad else pad
                pen.color = teal
                c.drawLine(x,y,if (right) left else left+w,top+row/2,pen)
                c.drawCircle(x,y,pad*1.5f,pen)
                pen.color = ink
                c.drawRoundRect(left,top+1,left+w,top+row-1,pad,pad,pen)
                pen.color = Color.WHITE
                val save = c.save()
                c.translate(left+pad,top+row/2-(pen.ascent()+pen.descent())/2)
                c.scale(min(1f,(w-pad*2)/pen.measureText(text)),1f)
                c.drawText(text,0f,0f,pen)
                c.restoreToCount(save)
            }
        }
    }
}

