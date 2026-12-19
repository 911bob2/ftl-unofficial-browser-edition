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
    @JSBody(script="return window.ftlGL.gl.canvas.width;")
    public static native int width();
    @JSBody(script="return window.ftlGL.gl.canvas.height;")
    public static native int height();
}
