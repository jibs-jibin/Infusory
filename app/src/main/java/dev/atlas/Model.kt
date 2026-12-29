package dev.atlas

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.opengl.GLES20.*
import android.opengl.GLUtils
import android.opengl.Matrix.*
import org.json.*
import java.nio.*
import kotlin.math.*

fun identity() = FloatArray(16).also { setIdentityM(it, 0) }
fun product(a: FloatArray, b: FloatArray) = FloatArray(16).also { multiplyMM(it,0,a,0,b,0) }
fun point(m: FloatArray, p: FloatArray) = FloatArray(4).also { multiplyMV(it,0,m,0,p,0) }
private fun JSONObject.vector(key: String, vararg fallback: Float): FloatArray {
    val a = optJSONArray(key) ?: return fallback
    return FloatArray(a.length()) { a.getDouble(it).toFloat() }
}
private fun JSONObject.local(): FloatArray {
    if (has("matrix")) return vector("matrix")
    val (x,y,z,w) = vector("rotation",0f,0f,0f,1f)
    val (a,b,c) = vector("translation",0f,0f,0f)
    val (u,v,t) = vector("scale",1f,1f,1f)
    return floatArrayOf(
        1-2*(y*y+z*z),2*(x*y+w*z),2*(x*z-w*y),0f,
        2*(x*y-w*z),1-2*(x*x+z*z),2*(y*z+w*x),0f,
        2*(x*z+w*y),2*(y*z-w*x),1-2*(x*x+y*y),0f,
        a,b,c,1f
    ).also { scaleM(it,0,u,v,t) }
}
private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
private fun JSONArray?.indicesOfNodes() = List(this?.length() ?: 0) { this!!.getInt(it) }

data class Anchor(val text: String, val world: FloatArray)
data class Piece(val world: FloatArray, val normal: FloatArray, val position: Int,
    val normals: Int, val uv: Int, val indices: Int, val count: Int,
    val tint: FloatArray, val texture: Int, val blend: Boolean)

class Model {
    val anchors = mutableListOf<Anchor>()
    val pieces = mutableListOf<Piece>()
    val fit = identity()
    val buffer = IntArray(1)
    private val textures = mutableMapOf<Int,Int>()

    // The supplied files use packed float attributes and unsigned short indices.
    fun load(assets: AssetManager, file: String) {
        val bytes = assets.open(file).use { it.readBytes() }
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(data.getInt(0) == 0x46546c67 && data.getInt(4) == 2)
        val size = data.getInt(12)
        val root = JSONObject(String(bytes,20,size,Charsets.UTF_8))
        val start = size + 28
        val views = root.getJSONArray("bufferViews").objects()
        val access = root.getJSONArray("accessors").objects()
        fun offset(i: Int): Int {
            val attr = access[i]
            val view = views[attr.getInt("bufferView")]
            require(!view.has("byteStride"))
            return view.optInt("byteOffset") + attr.optInt("byteOffset")
        }
        glGenBuffers(1,buffer,0)
        glBindBuffer(GL_ARRAY_BUFFER,buffer[0])
        data.position(start)
        glBufferData(GL_ARRAY_BUFFER,data.remaining(),data,GL_STATIC_DRAW)
        fun texture(info: JSONObject?): Int {
            if (info == null) return 0
            val source = root.getJSONArray("textures").getJSONObject(info.getInt("index")).getInt("source")
            return textures.getOrPut(source) {
                val view = views[root.getJSONArray("images").getJSONObject(source).getInt("bufferView")]
                val from = start + view.optInt("byteOffset")
                val length = view.getInt("byteLength")
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes,from,length,options)
                options.inJustDecodeBounds = false
                while (max(options.outWidth,options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 512)
                    options.inSampleSize = options.inSampleSize.coerceAtLeast(1)*2
                options.inPremultiplied = false
                val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes,from,length,options))
                val id = IntArray(1)
                glGenTextures(1,id,0)
                glBindTexture(GL_TEXTURE_2D,id[0])
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
                for (axis in intArrayOf(GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T))
                    glTexParameteri(GL_TEXTURE_2D,axis,GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GL_TEXTURE_2D,0,bitmap,0)
                bitmap.recycle()
                id[0]
            }
        }
        val low = FloatArray(3) { Float.POSITIVE_INFINITY }
        val high = FloatArray(3) { Float.NEGATIVE_INFINITY }
        val nodes = root.getJSONArray("nodes").objects()
        val meshes = root.getJSONArray("meshes").objects()
        val materials = root.getJSONArray("materials").objects()
        fun visit(index: Int, parent: FloatArray) {
            val node = nodes[index]
            val world = product(parent,node.local())
            node.optJSONObject("extras")?.optString("prop")?.takeIf { it.isNotBlank() }?.let {
                anchors.add(Anchor(it,world.copyOfRange(12,16)))
            }
            if (node.has("mesh")) {
                val inv = FloatArray(16)
                invertM(inv,0,world,0)
                val normal = FloatArray(16)
                transposeM(normal,0,inv,0)
                for (p in meshes[node.getInt("mesh")].getJSONArray("primitives").objects()) {
                    val attrs = p.getJSONObject("attributes")
                    val pos = attrs.getInt("POSITION")
                    val bounds = arrayOf(access[pos].vector("min"),access[pos].vector("max"))
                    for (k in 0..7) {
                        val corner = point(world,floatArrayOf(bounds[k and 1][0],bounds[k shr 1 and 1][1],bounds[k shr 2][2],1f))
                        for (i in 0..2) {
                            low[i] = min(low[i],corner[i])
                            high[i] = max(high[i],corner[i])
                        }
                    }
                    val mat = materials.getOrNull(p.optInt("material",-1)) ?: JSONObject()
                    val color = mat.optJSONObject("pbrMetallicRoughness") ?: JSONObject()
                    val idx = p.getInt("indices")
                    require(access[idx].getInt("componentType") == GL_UNSIGNED_SHORT)
                    val tint = color.vector("baseColorFactor",1f,1f,1f,1f)
                    for (i in 0..2) tint[i] = sqrt(tint[i])
                    pieces.add(Piece(world,normal,offset(pos),offset(attrs.getInt("NORMAL")),
                        offset(attrs.getInt("TEXCOORD_0")),offset(idx),access[idx].getInt("count"),
                        tint,texture(color.optJSONObject("baseColorTexture")),mat.optString("alphaMode")=="BLEND"))
                }
            }
            node.optJSONArray("children").indicesOfNodes().forEach { visit(it,world) }
        }
        root.getJSONArray("scenes").getJSONObject(root.optInt("scene")).getJSONArray("nodes")
            .indicesOfNodes().forEach { visit(it,identity()) }
        pieces.sortBy { it.blend }
        val s = 1.65f / (0..2).maxOf { high[it]-low[it] }.coerceAtLeast(.0001f)
        scaleM(fit,0,s,s,s)
        translateM(fit,0,-(high[0]+low[0])/2,-(high[1]+low[1])/2,-(high[2]+low[2])/2)
    }

    fun release() {
        glDeleteBuffers(1,buffer,0)
        glDeleteTextures(textures.size,textures.values.toIntArray(),0)
    }
}
