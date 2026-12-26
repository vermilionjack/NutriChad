@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package app.nutrichad

import androidx.compose.runtime.*
import kotlinx.cinterop.*
import platform.AVFoundation.*
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.*

// AVFoundation reports UPC-A as EAN-13 with a leading zero.
private fun barcodeValue(objectType:String?,raw:String?):String? {
    val code=raw?.takeIf(::isGtin) ?: return null
    return when(objectType) {
        AVMetadataObjectTypeEAN8Code -> code.takeIf { it.length==8 }
        AVMetadataObjectTypeEAN13Code -> code.takeIf { it.length==13 }?.let {
            if(it[0]=='0') it.drop(1) else it
        }
        AVMetadataObjectTypeUPCECode -> {
            if(code.length!=8) return null
            val zeroSuppressed=when(code[6]) {
                '0','1','2' -> code.substring(1,3)+code[6]+"0000"+code.substring(3,6)
                '3' -> code.substring(1,4)+"00000"+code.substring(4,6)
                '4' -> code.substring(1,5)+"00000"+code[5]
                else -> code.substring(1,6)+"0000"+code[6]
            }
            "${code[0]}$zeroSuppressed${code[7]}"
        }
        else -> null
    }
}

private class BarcodeController(
    private val prompt:String,
    private val cancelLabel:String,
    private val finished:(String?)->Unit
):UIViewController(null,null),AVCaptureMetadataOutputObjectsDelegateProtocol {
    private val session=AVCaptureSession()
    private val captureQueue=dispatch_queue_create("nutrichad.barcode.capture",null)
    private var done=false
    private var unavailable=false
    private val preview=AVCaptureVideoPreviewLayer(session=session)
    private val close=UIButton.buttonWithType(UIButtonTypeSystem)
    private val heading=UILabel().apply {
        text=prompt
        textColor=UIColor.whiteColor
        textAlignment=NSTextAlignmentCenter
        font=UIFont.boldSystemFontOfSize(17.0)
    }
    override fun viewDidLoad() {
        super.viewDidLoad()
        val content=view ?: return
        content.backgroundColor=UIColor.blackColor
        preview.videoGravity=AVLayerVideoGravityResizeAspectFill
        content.layer.addSublayer(preview)
        close.setTitle("×",UIControlStateNormal)
        close.backgroundColor=UIColor.blackColor.colorWithAlphaComponent(0.65)
        close.setTitleColor(UIColor.whiteColor,UIControlStateNormal)
        close.titleLabel?.font=UIFont.boldSystemFontOfSize(32.0)
        close.accessibilityLabel=cancelLabel
        close.addTarget(this,NSSelectorFromString("cancelScan"),UIControlEventTouchUpInside)
        content.addSubview(heading)
        content.addSubview(close)
        heading.translatesAutoresizingMaskIntoConstraints=false
        close.translatesAutoresizingMaskIntoConstraints=false
        NSLayoutConstraint.activateConstraints(listOf(
            close.leadingAnchor.constraintEqualToAnchor(content.leadingAnchor,constant=12.0),
            close.topAnchor.constraintEqualToAnchor(content.safeAreaLayoutGuide.topAnchor,constant=3.0),
            close.widthAnchor.constraintEqualToConstant(55.0),
            close.heightAnchor.constraintEqualToConstant(48.0),
            heading.leadingAnchor.constraintEqualToAnchor(content.leadingAnchor,constant=70.0),
            heading.trailingAnchor.constraintEqualToAnchor(content.trailingAnchor,constant=-70.0),
            heading.topAnchor.constraintEqualToAnchor(close.topAnchor),
            heading.heightAnchor.constraintEqualToAnchor(close.heightAnchor)
        ))
        val camera=AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo)
        val input=camera?.let { AVCaptureDeviceInput.deviceInputWithDevice(it,null) }
        val output=AVCaptureMetadataOutput()
        if(input==null || !session.canAddInput(input) || !session.canAddOutput(output)) {
            unavailable=true
            return
        }
        session.beginConfiguration()
        session.addInput(input)
        session.addOutput(output)
        output.setMetadataObjectsDelegate(this,queue=dispatch_get_main_queue())
        val desired=setOf(AVMetadataObjectTypeEAN13Code,AVMetadataObjectTypeEAN8Code,AVMetadataObjectTypeUPCECode)
        output.metadataObjectTypes=output.availableMetadataObjectTypes.filter { it in desired }
        session.commitConfiguration()
        unavailable=output.metadataObjectTypes.isEmpty()
        if(!unavailable) dispatch_async(captureQueue) { if(!session.running) session.startRunning() }
    }
    override fun viewDidAppear(animated:Boolean) {
        super.viewDidAppear(animated)
        if(unavailable) finish(null)
    }
    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        val content=view ?: return
        preview.frame=content.bounds

    }
    @ObjCAction fun cancelScan() { finish(null) }
    private fun finish(result:String?) {
        if(done) return
        done=true
        dispatch_async(captureQueue) { if(session.running) session.stopRunning() }
        dismissViewControllerAnimated(true) { finished(result) }
    }
    override fun captureOutput(output:AVCaptureOutput,didOutputMetadataObjects:List<*>,fromConnection:AVCaptureConnection) {
        didOutputMetadataObjects.filterIsInstance<AVMetadataMachineReadableCodeObject>()
            .firstNotNullOfOrNull { barcodeValue(it.type,it.stringValue) }?.let { finish(it) }
    }
}
@Composable fun rememberUiBarcode(read:(String)->Unit):()->Unit {
    val ctx=uiContext()
    val callback by rememberUpdatedState(read)
    var scanner by remember { mutableStateOf<BarcodeController?>(null) }
    fun failure() = uiToast(ctx,ctx.getString(R.string.scan_failed),false)
    fun open() {
        if(scanner!=null) return
        val controller=BarcodeController(ctx.getString(R.string.scan),ctx.getString(R.string.cancel)) { value ->
            scanner=null
            if(value==null) failure() else callback(value)
        }
        scanner=controller
        controller.modalPresentationStyle=UIModalPresentationFullScreen
        presentingController(ctx.controller).presentViewController(controller,true,null)
    }
    return {
        AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { allowed -> onMain {
            if(allowed) open() else failure()
        } }
    }
}
@Composable fun rememberUiDatePicker(initial:LocalDate,pick:(LocalDate)->Unit):()->Unit {
    val ctx=uiContext();val callback by rememberUpdatedState(pick)
    return {
        val formatter=NSDateFormatter().apply { locale=NSLocale(localeIdentifier="en_US_POSIX");dateFormat="yyyy-MM-dd" }
        val picker=UIDatePicker(frame=CGRectMake(0.0,40.0,270.0,195.0)).apply {
            datePickerMode=UIDatePickerMode.UIDatePickerModeDate
            preferredDatePickerStyle=UIDatePickerStyle.UIDatePickerStyleWheels
            formatter.dateFromString(initial.toString())?.let { date=it }
        }
        val alert=UIAlertController.alertControllerWithTitle(ctx.getString(R.string.open_calendar),message="\n\n\n\n\n\n\n\n\n",preferredStyle=UIAlertControllerStyleAlert)
        alert.view?.addSubview(picker)
        alert.addAction(UIAlertAction.actionWithTitle(ctx.getString(R.string.cancel),style=UIAlertActionStyleCancel,null))
        alert.addAction(UIAlertAction.actionWithTitle(ctx.getString(R.string.manual_confirm),style=UIAlertActionStyleDefault){ callback(LocalDate.parse(formatter.stringFromDate(picker.date))) })
        presentingController(ctx.controller).presentViewController(alert,true,null)
    }
}
