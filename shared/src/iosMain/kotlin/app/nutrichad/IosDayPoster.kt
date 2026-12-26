@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package app.nutrichad

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.jetbrains.skia.*
import platform.Foundation.*
import platform.UIKit.*
import platform.posix.*
import platform.zlib.*
import kotlin.math.ceil

// Original Android poster layout, with iOS Skia typography / raster transport. Geometry, theme,
// nutrient order, rounding, row labels, portrait opacity and strip dimensions are unchanged.
private class IosDayPoster(private val ctx:UiContext,private val day:LocalDate,private val data:ViewData,private val palette:Palette):UiDayPoster {
    private val rows=data.rows.sortedBy { it.time().toLocalTime() }
    private val bold=FontMgr.default.matchFamilyStyle("Roboto",FontStyle.BOLD) ?: FontMgr.default.matchFamilyStyle("Helvetica",FontStyle.BOLD)
    private val normal=FontMgr.default.matchFamilyStyle("Roboto",FontStyle.NORMAL) ?: FontMgr.default.matchFamilyStyle("Helvetica",FontStyle.NORMAL)
    private val titleFont=Font(bold,36f)
    private val titleLine=ceil(titleFont.metrics.descent-titleFont.metrics.ascent+titleFont.metrics.leading).toInt().coerceAtLeast(36)
    private fun lines(value:String):List<String> {
        val result=mutableListOf<String>();var line=""
        fun addWord(word:String){
            val next=if(line.isEmpty()) word else "$line $word"
            if(titleFont.measureTextWidth(next)<=435f){line=next;return}
            if(line.isNotEmpty()){result+=line;line=""}
            for(ch in word){if(titleFont.measureTextWidth(line+ch)>435f&&line.isNotEmpty()){result+=line;line=""};line+=ch}
        }
        value.split('\n').forEachIndexed { index,part -> if(index>0){result+=line;line=""};part.split(' ').filter{it.isNotEmpty()}.forEach(::addWord) }
        result+=line;return result
    }
    private val titles=rows.map{row->lines(row.second.item.snapshot.name.ifBlank{ctx.getString(R.string.unnamed,row.time().toLocalTime().toString().take(5))})}
    private val offsets=titles.runningFold(172){y,t->y+t.size*titleLine+70}
    val height=offsets.last()+318
    private val stats=rows.map{it.second.item}.progress(data.settings,day.toString())
    private val face=if(data.settings.hideChad)null else Path.makeFromSVGString(ctx.getString(R.string.chad_path))?.apply { fillMode=PathFillMode.EVEN_ODD }
    private val strip=2048
    override val count=(height+strip-1)/strip
    override fun heightAt(i:Int)=minOf(strip,height-i*strip)
    override fun render(i:Int):ImageBitmap {
        val surface=Surface.makeRasterN32Premul(1080,heightAt(i));val c=surface.canvas;c.translate(0f,-(i*strip).toFloat())
        draw(c,i*strip,i*strip+heightAt(i));return surface.makeImageSnapshot().toComposeImageBitmap().also { surface.close() }
    }
    private fun draw(c:Canvas,start:Int,end:Int) {
        val p=Paint().apply{isAntiAlias=true};fun ink(role:Role)=palette[role].toArgb()
        fun box(x:Int,y:Int,w:Int,h:Int,role:Role,r:Float=18f){p.color=if(role==Role.foodBg)palette.foodSurface(face!=null).toArgb() else ink(role);c.drawRRect(RRect.makeXYWH(x.toFloat(),y.toFloat(),w.toFloat(),h.toFloat(),r),p)}
        fun label(value:String,x:Int,y:Int,size:Int,role:Role,width:Int,endAlign:Boolean=false,strong:Boolean=false){
            p.color=ink(role);val font=Font(if(strong)bold else normal,size.toFloat());val measured=font.measureTextWidth(value)
            if(measured>width)font.size*=maxOf(0.65f,width/measured)
            var text=value;if(font.measureTextWidth(text)>width){while(text.isNotEmpty()&&font.measureTextWidth("$text…")>width)text=text.dropLast(1);text+="…"}
            val at=x.toFloat()-(if(endAlign)font.measureTextWidth(text) else 0f);c.drawString(text,at,y.toFloat(),font,p);font.close()
        }
        val names=listOf(R.string.short_kcal,R.string.short_p,R.string.short_f,R.string.short_c).map{ctx.getString(it)}
        val order=listOf(1,2,3,0);val ends=listOf(618,746,874,1018)
        c.clear(ink(Role.bg))
        val span=offsets.last()-172
        if(face!=null){val x=if(span<180)570f else 540f;val y=if(span<180)80f else 172f+span/2f;val side=if(span<180)150f else minOf(900f,span*0.94f);val tone=palette[Role.chad]
            c.save();c.translate(x,y);c.scale(side/1340f,side/1340f);c.translate(-505f,-646f);p.color=tone.copy(alpha=tone.alpha*0.095f).toArgb();c.drawPath(face,p);c.restore() }
        label("NutriChad",48,78,50,Role.active,540,strong=true);label(day.toString(),1032,76,36,Role.headerText,440,true,true);label(ctx.getString(R.string.product_column),60,149,33,Role.dim,410)
        order.forEachIndexed{j,index->label(names[index],ends[j],149,33,macroRoles[index],120,true,true)}
        rows.forEachIndexed{index,row->val item=row.second.item;val y=offsets[index];val h=offsets[index+1]-y-10;if(y>=end||y+h<start)return@forEachIndexed
            box(32,y,1016,h,Role.foodBg);p.color=ink(Role.itemName);titles[index].forEachIndexed{line,text->c.drawString(text,60f,y+11f-titleFont.metrics.ascent+line*titleLine,titleFont,p)}
            val amount=ctx.localized(item.portion.amount.raw())+" "+ctx.unitName(item.portion.unit);label(row.time().toLocalTime().toString().take(5)+"   ·   "+amount,60,y+h-16,31,Role.portion,430)
            order.forEachIndexed{j,k->label(ctx.localized(listOf(item).total(k)).removeSuffix(",0").removeSuffix(".0"),ends[j],y+h/2+13,38,macroRoles[k],124,true,true)} }
        val top=height-292;box(32,top,1016,250,Role.summaryBg,28f)
        stats.forEachIndexed{k,stat->val x=64+if(k==0)0 else(k-1)*322;val y=top+if(k==0)66 else 177;val w=if(k==0)952 else 305;val role=macroRoles[k]
            val target=stat.target?.let{" / "+ctx.localized(it.stripTrailingZeros().toPlainString())}.orEmpty();val unit=if(k==0)"" else ctx.getString(R.string.grams)
            label(names[k]+"  "+ctx.localized(stat.value(false))+target+unit,x,y,if(k==0)46 else 33,role,w,strong=true);box(x,y+21,w,14,Role.track)
            val filled=((stat.percent?.toFloat()?:0f).coerceIn(0f,100f)*w/100).toInt();if(filled>0)box(x,y+21,filled,14,role) }
        p.close()
    }
    // Stream one real RGBA PNG, one 2048px strip at a time (no giant GPU texture).
    fun write(path:String) {
        val file=checkNotNull(fopen(path,"wb"))
        fun writeBytes(bytes:ByteArray){if(bytes.isNotEmpty())bytes.usePinned{check(fwrite(it.addressOf(0),1uL,bytes.size.toULong(),file)==bytes.size.toULong())}}
        fun int(n:Int)=byteArrayOf((n ushr 24).toByte(),(n ushr 16).toByte(),(n ushr 8).toByte(),n.toByte())
        fun chunk(type:String,bytes:ByteArray){val tag=type.encodeToByteArray();val raw=tag+bytes;val crc=raw.usePinned{crc32(0uL,it.addressOf(0).reinterpret(),raw.size.toUInt()).toInt()};writeBytes(int(bytes.size));writeBytes(raw);writeBytes(int(crc))}
        try {
            writeBytes(byteArrayOf(137.toByte(),80,78,71,13,10,26,10));chunk("IHDR",int(1080)+int(height)+byteArrayOf(8,6,0,0,0))
            memScoped {
                val stream=alloc<z_stream>();memset(stream.ptr,0,sizeOf<z_stream>().toULong());check(deflateInit_(stream.ptr,Z_BEST_SPEED,zlibVersion(),sizeOf<z_stream>().toInt())==Z_OK)
                val output=ByteArray(32768);val scan=ByteArray(4321);val pixels=IntArray(1080)
                fun pump(input:ByteArray,flush:Int){input.usePinned{src->output.usePinned{dst->stream.next_in=src.addressOf(0).reinterpret();stream.avail_in=if(flush==Z_FINISH)0u else input.size.toUInt();do {stream.next_out=dst.addressOf(0).reinterpret();stream.avail_out=output.size.toUInt();val code=deflate(stream.ptr,flush);check(code==Z_OK||code==Z_STREAM_END);val written=output.size-stream.avail_out.toInt();if(written>0)chunk("IDAT",output.copyOf(written));if(code==Z_STREAM_END)break}while(stream.avail_in>0u||flush==Z_FINISH||stream.avail_out==0u)}}}
                try {repeat(count){i->val tile=render(i);repeat(tile.height){y->tile.readPixels(pixels,startX=0,startY=y,width=1080,height=1);var k=1;for(argb in pixels){scan[k++]=(argb ushr 16).toByte();scan[k++]=(argb ushr 8).toByte();scan[k++]=argb.toByte();scan[k++]=(argb ushr 24).toByte()};pump(scan,Z_NO_FLUSH)}};pump(byteArrayOf(0),Z_FINISH)}finally{deflateEnd(stream.ptr)}
            }
            chunk("IEND",byteArrayOf())
        }finally{check(fclose(file)==0)}
    }
}
internal fun uiDayPoster(ctx:UiContext,day:LocalDate,data:ViewData,palette:Palette):UiDayPoster=IosDayPoster(ctx,day,data,palette)
internal suspend fun uiDeliverDayShare(ctx:UiContext,day:LocalDate,format:String,content:String?,poster:UiDayPoster?,cached:UiFile?,copy:Boolean):UiFile? {
    if(content!=null&&(copy||content.length<=100000)) {
        if(copy)onMain{UIPasteboard.generalPasteboard.string=content} else onMain{presentingController(ctx.controller).presentViewController(UIActivityViewController(activityItems=listOf(content),applicationActivities=null),true,null)}
        return cached
    }
    val url=cached?:withContext(Dispatchers.IO){val uri=temporaryUiFile("NutriChad-$day-",".$format");val path=checkNotNull(uri.path);if(content!=null)File(path).writeBytes(content.encodeToByteArray())else (requireNotNull(poster) as IosDayPoster).write(path);uri}
    if(copy) onMain{if(format=="png")UIPasteboard.generalPasteboard.setData(checkNotNull(NSData.dataWithContentsOfURL(url)),forPasteboardType="public.png") else UIPasteboard.generalPasteboard.URL=url}
    else onMain { val activity=UIActivityViewController(activityItems=listOf(url),applicationActivities=null);activity.popoverPresentationController?.sourceView=ctx.controller.view;presentingController(ctx.controller).presentViewController(activity,true,null) }
    return url
}
