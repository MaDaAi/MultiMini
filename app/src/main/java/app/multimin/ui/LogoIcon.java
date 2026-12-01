package app.multimin.ui;
import javax.swing.Icon;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.concurrent.ConcurrentHashMap;
/**
 * The publisher-supplied logo (multimini-logo.png, rendered from multimin-logo.svg),
 * scaled once per device size and cached so small window and taskbar icons stay sharp.
 */
final class LogoIcon implements Icon {

 private static final ConcurrentHashMap<Integer,BufferedImage> CACHE=new ConcurrentHashMap<>();
 private static volatile BufferedImage master;
 private final int size;
 LogoIcon(int size){this.size=size;}

 private static BufferedImage master(){
  BufferedImage image=master;
  if(image!=null)return image;
  synchronized(LogoIcon.class){
   if(master!=null)return master;
   try(var in=LogoIcon.class.getResourceAsStream("/app/multimin/multimini-logo.png")){
    BufferedImage loaded=in==null?null:javax.imageio.ImageIO.read(in);
    if(loaded!=null){
     image=new BufferedImage(loaded.getWidth(),loaded.getHeight(),BufferedImage.TYPE_INT_ARGB);
     Graphics2D g=image.createGraphics();g.drawImage(loaded,0,0,null);g.dispose();
    }
   }catch(java.io.IOException ignored){}
   if(image==null)image=new BufferedImage(1,1,BufferedImage.TYPE_INT_ARGB); // resource missing: draw nothing
   master=image;
   return image;
  }
 }

 /** Halve with bilinear filtering until close to the target, then do the final step: no aliasing at 16-32 px. */
 private static BufferedImage render(int size){return CACHE.computeIfAbsent(Math.max(1,size),n->{
  BufferedImage current=master();
  int w=current.getWidth(),h=current.getHeight();
  while(w/2>=n&&h/2>=n){
   w/=2;h/=2;
   current=scaled(current,w,h);
  }
  return current.getWidth()==n&&current.getHeight()==n?current:scaled(current,n,n);
 });}

 private static BufferedImage scaled(BufferedImage source,int width,int height){
  BufferedImage out=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
  Graphics2D g=out.createGraphics();
  g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
  g.setRenderingHint(RenderingHints.KEY_RENDERING,RenderingHints.VALUE_RENDER_QUALITY);
  g.drawImage(source,0,0,width,height,null);g.dispose();
  return out;
 }

 public int getIconWidth(){return size;}public int getIconHeight(){return size;}
 public void paintIcon(Component c,Graphics graphics,int x,int y){Graphics2D g=(Graphics2D)graphics.create();int pixels=Math.max(size,(int)Math.ceil(size*g.getTransform().getScaleX()));g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);g.drawImage(render(pixels),x,y,size,size,null);g.dispose();}
 BufferedImage toImage(){return render(size);}
}
