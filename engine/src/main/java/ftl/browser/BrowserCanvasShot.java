package ftl.browser;
import org.teavm.jso.JSBody;
/** The game canvas as a PNG data URL, read right after a frame is drawn (diagnostics that compare frames). */
public final class BrowserCanvasShot {
    private BrowserCanvasShot() {}
    @JSBody(script="return window.ftlGL.gl.canvas.toDataURL('image/png');")
    public static native String png();
    /** Diagnostics that draw frames of other shapes in one go (BrowserHudLayoutElementDiagnostics): the canvas and viewport to w x h. */
    @JSBody(params={"w","h"},script="var gl=window.ftlGL.gl;if(gl.canvas.width!==w||gl.canvas.height!==h){gl.canvas.width=w;gl.canvas.height=h;}gl.viewport(0,0,w,h);")
    public static native void size(int w,int h);
    /**
     * The drawn frame's region (x, y, w, h), from the top left, as a PNG data URL, read from the drawing buffer as png() is
     * (diagnostics that compare small crops).
     */
    @JSBody(params={"x","y","w","h"},script="var gl=window.ftlGL.gl;var fb=gl.getParameter(gl.FRAMEBUFFER_BINDING);gl.bindFramebuffer(gl.FRAMEBUFFER,null);"
        + "var px=new Uint8Array(w*h*4);gl.readPixels(x,gl.drawingBufferHeight-y-h,w,h,gl.RGBA,gl.UNSIGNED_BYTE,px);gl.bindFramebuffer(gl.FRAMEBUFFER,fb);"
        + "var c=document.createElement('canvas');c.width=w;c.height=h;var ctx=c.getContext('2d');var im=ctx.createImageData(w,h);"
        + "for(var r=0;r<h;r++){im.data.set(px.subarray((h-1-r)*w*4,(h-r)*w*4),r*w*4);}"
        + "for(var k=3;k<im.data.length;k+=4){im.data[k]=255;}ctx.putImageData(im,0,0);return c.toDataURL('image/png');")
    public static native String pngRegion(int x,int y,int w,int h);
    @JSBody(script="return window.ftlGL.gl.canvas.width;")
    public static native int width();
    @JSBody(script="return window.ftlGL.gl.canvas.height;")
    public static native int height();
}
