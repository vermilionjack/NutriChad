@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package app.nutrichad

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.cinterop.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.decodeToImageBitmap
import platform.Foundation.*
import platform.UIKit.*
import platform.UniformTypeIdentifiers.*
import platform.CoreGraphics.*
import platform.posix.memcpy
import platform.darwin.*

typealias UiFile = NSURL
internal fun ByteArray.asNSData(): NSData = if(isEmpty()) NSData.create(bytes=null,length=0u) else usePinned {
    NSData.create(bytes=it.addressOf(0),length=size.toULong())
}
internal fun NSData.asByteArray(): ByteArray = ByteArray(length.toInt()).also { result ->
    if(result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0),bytes,length) }
}
internal fun File.asUrl():NSURL = NSURL.fileURLWithPath(path)
internal fun temporaryUiFile(prefix:String, suffix:String):NSURL = NSURL.fileURLWithPath(NSTemporaryDirectory()+prefix+NSUUID().UUIDString+suffix)
internal fun removeUiFile(url:NSURL) { NSFileManager.defaultManager.removeItemAtURL(url,null) }
internal fun onMain(block:()->Unit) {
    if(NSThread.isMainThread) block() else dispatch_async(dispatch_get_main_queue(),block)
}
internal fun presentingController(controller:UIViewController):UIViewController {
    var current=controller
    while(current.presentedViewController!=null) current=checkNotNull(current.presentedViewController)
    return current
}
private fun resizedImage(image:UIImage,pixels:Int):UIImage {
    val (width,height)=image.size.useContents { width to height }
    require(width>0 && height>0)
    val scale=minOf(1.0,pixels/maxOf(width,height))
    val size=CGSizeMake(maxOf(1.0,width*scale),maxOf(1.0,height*scale))
    UIGraphicsBeginImageContextWithOptions(size,false,1.0)
    try {
        image.drawInRect(CGRectMake(0.0,0.0,width*scale,height*scale))
        return checkNotNull(UIGraphicsGetImageFromCurrentImageContext())
    } finally { UIGraphicsEndImageContext() }
}
fun uiDecodePhoto(bytes:ByteArray,pixels:Int):ImageBitmap? = runCatching {
    require(bytes.size<=8*1024*1024)
    val image=checkNotNull(UIImage(data=bytes.asNSData()))
    val jpg=checkNotNull(UIImageJPEGRepresentation(resizedImage(image,pixels),0.92))
    jpg.asByteArray().decodeToImageBitmap()
}.getOrNull()

private class PickerRetention { var delegate:NSObject?=null }
private fun pickImage(controller:UIViewController,retained:PickerRetention,camera:Boolean,onUnavailable:()->Unit,result:(UiFile?,()->Unit)->Unit) {
    val type=if(camera) UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera else UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypePhotoLibrary
    if(!UIImagePickerController.isSourceTypeAvailable(type)) { onUnavailable(); return }
    val picker=UIImagePickerController().apply { sourceType=type; allowsEditing=false }
    val delegate=object:NSObject(),UIImagePickerControllerDelegateProtocol,UINavigationControllerDelegateProtocol {
        override fun imagePickerController(picker:UIImagePickerController,didFinishPickingMediaWithInfo:Map<Any?,*>) {
            val image=didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
            val url=image?.let { runCatching {
                val jpeg=checkNotNull(UIImageJPEGRepresentation(resizedImage(it,512),0.88)); val temp=temporaryUiFile("nutrition-photo-",".jpg")
                check(jpeg.writeToURL(temp,true)); temp
            }.getOrNull() }
            picker.dismissViewControllerAnimated(true) {
                retained.delegate=null
                if(url==null) onUnavailable() else result(url) { removeUiFile(url) }
            }
        }
        override fun imagePickerControllerDidCancel(picker:UIImagePickerController) {
            picker.dismissViewControllerAnimated(true) { retained.delegate=null; result(null) {} }
        }
    }
    retained.delegate=delegate; picker.delegate=delegate
    presentingController(controller).presentViewController(picker,true,null)
}
@Composable fun rememberUiPickPhoto(onResult:(UiFile?)->Unit):()->Unit {
    val ctx=uiContext(); val retained=remember { PickerRetention() }; val callback by rememberUpdatedState(onResult)
    return { pickImage(ctx.controller,retained,false,{ callback(null) }) { url,_ -> callback(url) } }
}
@Composable fun rememberUiCapturePhoto(onResult:(UiFile?,()->Unit)->Unit,onUnavailable:()->Unit):()->Unit {
    val ctx=uiContext(); val retained=remember { PickerRetention() }; val callback by rememberUpdatedState(onResult);val missing by rememberUpdatedState(onUnavailable)
    return { pickImage(ctx.controller,retained,true,missing,callback) }
}
private fun documentTypes(types:Array<String>):List<UTType> = types.map {
    when { it.startsWith("image/") -> UTTypeImage; it.contains("json") -> UTTypeJSON; it.contains("zip") -> UTTypeZIP; else -> UTTypeItem }
}.distinct()
@Composable fun rememberUiOpenDocument(mimeTypes:Array<String>,onResult:(UiFile?)->Unit):()->Unit {
    val ctx=uiContext(); val held=remember { PickerRetention() };val callback by rememberUpdatedState(onResult)
    return {
        val picker=UIDocumentPickerViewController(forOpeningContentTypes=documentTypes(mimeTypes),asCopy=true)
        picker.allowsMultipleSelection=false
        val delegate=object:NSObject(),UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller:UIDocumentPickerViewController,didPickDocumentsAtURLs:List<*>) {
                held.delegate=null; callback(didPickDocumentsAtURLs.firstOrNull() as? NSURL)
            }
            override fun documentPickerWasCancelled(controller:UIDocumentPickerViewController) { held.delegate=null;callback(null) }
        }
        held.delegate=delegate;picker.delegate=delegate
        presentingController(ctx.controller).presentViewController(picker,true,null)
    }
}
@Composable fun rememberUiExportZip(onResult:(UiFile?)->Unit):(String)->Unit {
    val callback by rememberUpdatedState(onResult)
    return { name -> callback(NSURL.fileURLWithPath(NSTemporaryDirectory()+name.substringAfterLast('/').substringAfterLast('\\'))) }
}
private fun shareOrSaveDocument(controller:UIViewController,url:NSURL) {
    val picker=UIDocumentPickerViewController(forExportingURLs=listOf(url),asCopy=true)
    presentingController(controller).presentViewController(picker,true,null)
}
internal fun uiSaveDocument(url:NSURL) { onMain { shareOrSaveDocument(IosRuntime.controller,url) } }
fun uiOpenUrl(ctx:UiContext,url:String) { onMain { NSURL.URLWithString(url)?.let { UIApplication.sharedApplication.openURL(it,emptyMap<Any?,Any?>(),null) } } }

class ImportGate {
    private val stage=MutableStateFlow("reading")
    fun cancel()=stage.compareAndSet("reading","cancelled")
    fun check()=check(stage.value!="cancelled") { "cancelled" }
    fun commit()=check(stage.compareAndSet("reading","commit")) { "cancelled" }
}
class Files(private val store:Store) {
    fun photo(uri:UiFile):String {
        val scoped=uri.startAccessingSecurityScopedResource()
        try {
            val image=checkNotNull(UIImage(contentsOfFile=checkNotNull(uri.path)))
            val jpeg=checkNotNull(UIImageJPEGRepresentation(resizedImage(image,512),0.88)).asByteArray()
            require(jpeg.size in 1..524288)
            val id=jpeg.digest();store.temp(id).writeBytes(jpeg);return id
        } finally { if(scoped) uri.stopAccessingSecurityScopedResource() }
    }
    fun theme(uri:UiFile):String {
        val scoped=uri.startAccessingSecurityScopedResource()
        try { val bytes=checkNotNull(NSData.dataWithContentsOfURL(uri)).asByteArray();require(bytes.size<=65536);return bytes.decodeToString(throwOnInvalidSequence=true) }
        finally { if(scoped) uri.stopAccessingSecurityScopedResource() }
    }
    fun export(uri:UiFile) {
        val file=File(checkNotNull(uri.path)); store.export(file);uiSaveDocument(uri)
    }
    fun prepare(uri:UiFile,themes:Themes,gate:ImportGate):Plan {
        val file=File(store.cache,"restore-${NSUUID().UUIDString}.zip")
        val scoped=uri.startAccessingSecurityScopedResource()
        try {
            val input=checkNotNull(NSInputStream.inputStreamWithURL(uri));val out=checkNotNull(NSOutputStream.outputStreamToFileAtPath(file.path,false))
            input.open();out.open()
            try {
                val buffer=ByteArray(65536);var size=0L
                buffer.usePinned { pinned ->
                    while(true) {
                        gate.check();val n=input.read(pinned.addressOf(0).reinterpret(),buffer.size.toULong()).toInt();require(n>=0);if(n==0) break
                        size+=n;require(size<=536870912)
                        val free=(NSFileManager.defaultManager.attributesOfFileSystemForPath(store.cache.path,null)?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: Long.MAX_VALUE
                        require(free>2*size+16777216) { "copy_space:${2*size/1048576+16}" }
                        var offset=0;while(offset<n){val written=out.write(pinned.addressOf(offset).reinterpret(),(n-offset).toULong()).toInt();check(written>0);offset+=written}
                    }
                }
            } finally { input.close();out.close() }
            val plan=store.inspect(file) { themes.resolve(it) };gate.check();return plan
        } catch(e:Exception) { file.delete();throw e } finally { if(scoped) uri.stopAccessingSecurityScopedResource() }
    }
}
