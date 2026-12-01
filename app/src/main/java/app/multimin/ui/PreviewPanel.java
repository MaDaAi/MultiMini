package app.multimin.ui;

import app.multimin.model.Source;
import app.multimin.model.View;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.function.IntConsumer;

public final class PreviewPanel extends JPanel {
    private final Palette palette;
    private final FrameTextureCache frameTextures = new FrameTextureCache();
    private final WindowSurfaceCompositor windowSurfaces = new WindowSurfaceCompositor();
    private View view;
    private boolean guiHelpers=true;
    public void setGuiHelpers(boolean visible){guiHelpers=visible;repaint();}
    private IntConsumer selectionListener = ignored -> {};
    private Runnable changeListener = () -> {};
    private int selectedIndex = 1;
    private Rectangle canvas = new Rectangle();
    private boolean resizing;
    private boolean dragging;
    private Handle activeHandle = Handle.NONE;
    private boolean shiftFreeResize;
    private Point dragStart;
    private int startX, startY, startScale;
    private int snapX=-1,snapY=-1,guideX=-1,guideY=-1;
    private final Timer guideTimer=new Timer(500,e->{guideX=guideY=-1;repaint();});
    private int snapPosition(int position,int size,boolean horizontal,Source moving){
        int best=position,line=-1;double distance=7.0;
        java.util.List<Integer> targets=new java.util.ArrayList<>();
        int origin=horizontal?canvas.x:canvas.y,extent=horizontal?canvas.width:canvas.height;
        targets.add(origin);targets.add(origin+extent/2);targets.add(origin+extent);
        for(int i=0;i<view.sources.size();i++){Source other=view.sources.get(i);if(other==moving||!other.visible)continue;Rectangle r=boundsFor(other);int edge=horizontal?r.x:r.y,length=horizontal?r.width:r.height;targets.add(edge);targets.add(edge+length/2);targets.add(edge+length);}
        for(int target:targets)for(int offset:new int[]{0,size/2,size}){double delta=Math.abs(target-(position+offset));if(delta<distance){distance=delta;best=target-offset;line=target;}}
        int previous=horizontal?snapX:snapY;if(horizontal)snapX=line;else snapY=line;
        if(line!=previous){if(horizontal)guideX=line;else guideY=line;if(line>=0){guideTimer.setRepeats(false);guideTimer.restart();}}
        return best;
    }
    private boolean locked;
    private Source linuxDirectSource;
    void setLinuxDirectSource(Source source) { linuxDirectSource=source; repaint(); }
    boolean hasLinuxDirectSource() { return linuxDirectSource!=null; }
    static Source linuxDirectCandidate(View view) {
        Source only=null;
        for(int i=0;i<view.sources.size();i++) {
            Source source=view.sources.get(i);
            if(!source.visible)continue;
            if(only!=null)return null;
            only=source;
        }
        if(only==null || !only.usesWindowTarget() || !only.nativePresentationEnabled || only.opacity!=100
            || only.nativeWindowHandle==0 || only.liveFrame==null || view.controlSource<0
            || view.controlSource>=view.sources.size() || view.sources.get(view.controlSource)!=only)return null;
        return only;
    }
    private boolean nativePresentationAllowed = true;
    public void setNativePresentationAllowed(boolean allowed) {
        if(nativePresentationAllowed!=allowed){nativePresentationAllowed=allowed;windowSurfaces.reset();repaint();}
    }
    private volatile double measuredFps;
    private volatile double lastPaintMillis;
    private long paintSampleStarted = System.nanoTime();
    private int paintsInSample;

    private enum Handle { NONE, NORTH_WEST, NORTH, NORTH_EAST, EAST, SOUTH_EAST, SOUTH, SOUTH_WEST, WEST }

    public PreviewPanel(Palette palette, View view) {
        this.palette = palette;
        this.view = view;
        getAccessibleContext().setAccessibleName("Composition preview");
        getAccessibleContext().setAccessibleDescription("Visual composition of the current view. Select sources in the Sources list; opacity and size controls are available beside it.");
        setOpaque(true);
        setBackground(new Color(14, 16, 20));
        MouseAdapter interaction = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) { if (event.isPopupTrigger()) showTransformMenu(event); else beginInteraction(event); }
            @Override public void mouseDragged(MouseEvent event) { updateInteraction(event); }
            @Override public void mouseReleased(MouseEvent event) { if (event.isPopupTrigger()) showTransformMenu(event); dragStart = null; resizing = false; dragging = false; activeHandle = Handle.NONE; }
        };
        addMouseListener(interaction);
        addMouseMotionListener(interaction);
    }

    public void setView(View view) { guideTimer.stop();snapX=snapY=guideX=guideY=-1; windowSurfaces.reset(); this.view = view; frameTextures.retain(view.sources); selectedIndex = Math.min(1, view.sources.size() - 1); repaint(); }
    public Rectangle sourceBoundsInPanel(int index) {
        if (index < 0 || index >= view.sources.size()) return new Rectangle();
        if (locked) canvas = new Rectangle(0, 0, getWidth(), getHeight());
        else {
            int margin = 34, width = Math.max(240, getWidth() - margin * 2);
            int height = Math.min(Math.max(150, getHeight() - margin * 2), width * 9 / 16);
            canvas = new Rectangle((getWidth() - width) / 2, (getHeight() - height) / 2, width, height);
        }
        return boundsFor(view.sources.get(index));
    }
    public Rectangle sourceBoundsOnScreen(int index) {
        if (index < 0 || index >= view.sources.size() || !isShowing()) return new Rectangle();
        Rectangle bounds = sourceBoundsInPanel(index);
        Point location = getLocationOnScreen(); bounds.translate(location.x, location.y);
        return toPhysicalScreenBounds(bounds, getGraphicsConfiguration());
    }

    public static Rectangle toPhysicalScreenBounds(Rectangle bounds, GraphicsConfiguration configuration) {
        bounds = new Rectangle(bounds);
        if (configuration != null) {
            double sx = configuration.getDefaultTransform().getScaleX();
            double sy = configuration.getDefaultTransform().getScaleY();
            if (sx != 1.0 || sy != 1.0) {
                bounds = new Rectangle((int) Math.round(bounds.x * sx), (int) Math.round(bounds.y * sy),
                    (int) Math.round(bounds.width * sx), (int) Math.round(bounds.height * sy));
            }
        }
        return bounds;
    }
    public void setSelectedIndex(int index) { selectedIndex = index; repaint(); }
    public double getMeasuredFps() { return measuredFps; }
    public double getLastPaintMillis() { return lastPaintMillis; }
    public int getAcceleratedSourceCount() { return frameTextures.countAcceleratedSources(); }

    /**
     * Called on the EDT after a source received a new capture. On Linux/macOS every full-frame
     * repaint uploads the whole frame to the X server, so only the rows that actually changed
     * are repainted; Swing keeps the rest from the previous paint. Other platforms repaint fully.
     */
    void sourceFrameChanged(Source source, java.awt.image.BufferedImage previous) {
        java.awt.image.BufferedImage frame = source.liveFrame;
        int index = view.sources.indexOf(source);
        if (!app.multimin.backend.PlatformSupport.isPortable() || frame == null || previous == null || previous == frame
            || index < 0 || source.nativeCompositionActive || source == linuxDirectSource
            || (locked && needsTransparentOverlay()) || getWidth() <= 0 || getHeight() <= 0
            || !isSourceRendered(index) || previous.getType() != frame.getType()) { repaint(); return; }
        int[] rows = FrameDiff.changedRows(previous, frame);
        if (rows == null) return;
        Rectangle bounds = sourceBoundsInPanel(index);
        int height = Math.max(1, frame.getHeight());
        int top = bounds.y + (int) Math.floor((double) rows[0] * bounds.height / height) - 2;
        int bottom = bounds.y + (int) Math.ceil((double) rows[1] * bounds.height / height) + 2;
        if (bottom - top >= bounds.height) { repaint(); return; }
        repaint(bounds.x - 2, top, bounds.width + 4, bottom - top);
    }
    @Override public void removeNotify() { guideTimer.stop();guideX=guideY=snapX=snapY=-1; if(linuxOverlayFrame!=null){linuxOverlayFrame.flush();linuxOverlayFrame=null;} windowSurfaces.close(); frameTextures.close(); if(stageCache!=null){stageCache.flush();stageCache=null;stageKey="";} super.removeNotify(); }
    public void setLocked(boolean locked) { if(!locked)windowSurfaces.reset(); this.locked = locked; setOpaque(!locked); dragStart = null; resizing = false; setCursor(Cursor.getDefaultCursor()); repaint(); }
    public void refreshNativePresentation() {
        if(!locked || !nativePresentationAllowed)return;
        boolean active=false;for(int i=0;i<view.sources.size();i++)active|=view.sources.get(i).nativeCompositionActive;
        if(!active){ if(windowSurfaces.retryDue())repaint(); return; }
        canvas=new Rectangle(0,0,getWidth(),getHeight());
        windowSurfaces.update(this,view,canvas,true,this::sourceBoundsInPanel);
    }
    public boolean isSourceRendered(int index) {
        Source source = view.sources.get(index);
        return source.visible && !(locked && index == view.sources.size()-1 && source.kind == Source.Kind.DISPLAY
            && source.displayDeviceIndex == 0 && source.opacity == 100 && source.scale == 100 && source.x == 0 && source.y == 0
            && (source.scaleX < 0 || source.scaleX == 100) && (source.scaleY < 0 || source.scaleY == 100));
    }
    public void onSelectionChanged(IntConsumer listener) { selectionListener = listener == null ? ignored -> {} : listener; }
    public void onSourceChanged(Runnable listener) { changeListener = listener == null ? () -> {} : listener; }

    private Rectangle boundsFor(Source source) {
        // The reference size is only set during multitask mode and briefly after it.
        int sourceWidth=source.inputReferenceWidth>0?source.inputReferenceWidth:source.nativeSourceWidth>0?source.nativeSourceWidth:source.liveFrame==null?0:source.liveFrame.getWidth();
        int sourceHeight=source.inputReferenceHeight>0?source.inputReferenceHeight:source.nativeSourceHeight>0?source.nativeSourceHeight:source.liveFrame==null?0:source.liveFrame.getHeight();
        double aspect = sourceHeight==0 ? 16.0/9.0 : (double)sourceWidth/sourceHeight;
        int fitWidth = canvas.width, fitHeight = canvas.height;
        if ((source.kind == Source.Kind.WINDOW || source.kind == Source.Kind.GAME) && sourceWidth>0 && sourceHeight>0) {
            DisplayMode display = referenceDisplay();
            // Captures are physical pixels. Windows/Linux report the display in
            // pixels too, but macOS reports Retina displays in points, which made
            // every Mac source twice too large ("zoomed in").
            double displayScale = macBackingScale();
            fitWidth = Math.max(1, (int) Math.round((double) sourceWidth * canvas.width / Math.max(1, display.getWidth() * displayScale)));
            fitHeight = Math.max(1, (int) Math.round((double) sourceHeight * canvas.height / Math.max(1, display.getHeight() * displayScale)));
        } else if ((double) fitWidth / Math.max(1, fitHeight) > aspect) fitWidth = (int) (fitHeight * aspect);
        else fitHeight = (int) (fitWidth / aspect);
        int width = Math.max(20, fitWidth * (source.scaleX < 0 ? source.scale : source.scaleX) / 100);
        int height = Math.max(20, fitHeight * (source.scaleY < 0 ? source.scale : source.scaleY) / 100);
        int x = canvas.x + (canvas.width - width) * source.x / 100;
        int y = canvas.y + (canvas.height - height) * source.y / 100;
        return new Rectangle(x, y, width, height);
    }

    /** Retina factor on macOS (DisplayMode is in points there); 1 elsewhere. */
    static double macBackingScale(GraphicsConfiguration configuration) {
        if (!app.multimin.backend.PlatformSupport.isMac()) return 1.0;
        GraphicsConfiguration config = configuration != null ? configuration
            : GraphicsEnvironment.isHeadless() ? null : GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
        return config == null ? 1.0 : Math.max(1.0, config.getDefaultTransform().getScaleX());
    }
    private double macBackingScale() { return macBackingScale(getGraphicsConfiguration()); }

    private DisplayMode cachedDisplayMode;
    private GraphicsDevice cachedDisplayDevice;
    private long cachedDisplayAt;

    private DisplayMode referenceDisplay() {
        GraphicsConfiguration configuration = getGraphicsConfiguration();
        GraphicsDevice device = configuration == null ? GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()
            : configuration.getDevice();
        if (!app.multimin.backend.PlatformSupport.isPortable()) return device.getDisplayMode();
        // On X11 every getDisplayMode() is a synchronous RandR round trip that waits for the
        // server to drain queued frame uploads; it was called several times per paint.
        long now = System.nanoTime();
        if (cachedDisplayMode == null || device != cachedDisplayDevice || now - cachedDisplayAt > 500_000_000L) {
            cachedDisplayMode = device.getDisplayMode(); cachedDisplayDevice = device; cachedDisplayAt = now;
        }
        return cachedDisplayMode;
    }

    private void beginInteraction(MouseEvent event) {
        guideTimer.stop();guideX=guideY=snapX=snapY=-1;
        if (locked) return;
        if (SwingUtilities.isRightMouseButton(event)) { showTransformMenu(event); return; }
        if (selectedIndex >= 0 && selectedIndex < view.sources.size()) {
            Source selected = view.sources.get(selectedIndex);
            if (selected.visible) {
                Rectangle bounds = boundsFor(selected);
                Handle handle = handleAt(bounds, event.getPoint());
                if (handle != Handle.NONE) { beginResize(selected, bounds, handle, event); return; }
            }
        }
        for (int index = 0; index < view.sources.size(); index++) {
            Source source = view.sources.get(index);
            if (!source.visible) continue;
            Rectangle bounds = boundsFor(source);
            Handle handle = handleAt(bounds, event.getPoint());
            if (bounds.contains(event.getPoint()) || handle != Handle.NONE) {
                selectedIndex = index;
                selectionListener.accept(index);
                if (handle != Handle.NONE) beginResize(source, bounds, handle, event);
                else {
                    resizing = false; dragging = true;
                    dragStart = event.getPoint();
                    startX = source.x; startY = source.y;
                    setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                }
                repaint();
                return;
            }
        }
        setCursor(Cursor.getDefaultCursor());
    }

    private void beginResize(Source source, Rectangle bounds, Handle handle, MouseEvent event) {
        resizing = true; dragging = false; activeHandle = handle; shiftFreeResize = event.isShiftDown();
        dragStart = event.getPoint(); startX = source.x; startY = source.y; startScale = source.scale;
        startScaleX = source.scaleX < 0 ? source.scale : source.scaleX;
        startScaleY = source.scaleY < 0 ? source.scale : source.scaleY;
        startWidth = Math.max(1, bounds.width); startHeight = Math.max(1, bounds.height);
        setCursor(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR));
    }

    private int startScaleX, startScaleY, startWidth, startHeight;

    private Handle handleAt(Rectangle b, Point p) {
        int cx = b.x + b.width / 2, cy = b.y + b.height / 2;
        int[][] points = {{b.x, b.y}, {cx, b.y}, {b.x + b.width, b.y}, {b.x + b.width, cy},
            {b.x + b.width, b.y + b.height}, {cx, b.y + b.height}, {b.x, b.y + b.height}, {b.x, cy}};
        Handle[] handles = Handle.values();
        for (int i = 1; i < handles.length; i++) if (new Rectangle(points[i - 1][0] - 6, points[i - 1][1] - 6, 12, 12).contains(p)) return handles[i];
        return Handle.NONE;
    }

    private void showTransformMenu(MouseEvent event) {
        if (locked) return;
        int index = selectedIndex;
        boolean clickedSource = false;
        for (int candidate = 0; candidate < view.sources.size(); candidate++) {
            Source underPointer = view.sources.get(candidate);
            if (underPointer.visible && boundsFor(underPointer).contains(event.getPoint())) { index = candidate; clickedSource = true; break; }
        }
        if (!clickedSource && (index < 0 || index >= view.sources.size() || !boundsFor(view.sources.get(index)).contains(event.getPoint()))) return;
        if (index < 0 || index >= view.sources.size()) return;
        Source source = view.sources.get(index);
        selectedIndex = index; selectionListener.accept(index);
        JPopupMenu menu = new JPopupMenu();
        JCheckBoxMenuItem free = new JCheckBoxMenuItem("Free transform", source.freeTransform);
        free.addActionListener(action -> {
            source.freeTransform = free.isSelected();
            if (source.freeTransform) {
                source.scaleX = source.scaleX < 0 ? source.scale : source.scaleX;
                source.scaleY = source.scaleY < 0 ? source.scale : source.scaleY;
            } else { source.scaleX = -1; source.scaleY = -1; }
            repaint(); changeListener.run();
        });
        menu.add(free);
        menu.show(this, event.getX(), event.getY());
    }

    private void updateInteraction(MouseEvent event) {
        if (locked) return;
        if (dragStart == null || selectedIndex < 0 || selectedIndex >= view.sources.size()) return;
        Source source = view.sources.get(selectedIndex);
        int dx = event.getX() - dragStart.x, dy = event.getY() - dragStart.y;
        if (resizing) {
            boolean west = activeHandle == Handle.NORTH_WEST || activeHandle == Handle.WEST || activeHandle == Handle.SOUTH_WEST;
            boolean east = activeHandle == Handle.NORTH_EAST || activeHandle == Handle.EAST || activeHandle == Handle.SOUTH_EAST;
            boolean north = activeHandle == Handle.NORTH_WEST || activeHandle == Handle.NORTH || activeHandle == Handle.NORTH_EAST;
            boolean south = activeHandle == Handle.SOUTH_WEST || activeHandle == Handle.SOUTH || activeHandle == Handle.SOUTH_EAST;
            int nextX = startScaleX, nextY = startScaleY;
            if (west) nextX -= dx * 100 / Math.max(1, canvas.width);
            if (east) nextX += dx * 100 / Math.max(1, canvas.width);
            if (north) nextY -= dy * 100 / Math.max(1, canvas.height);
            if (south) nextY += dy * 100 / Math.max(1, canvas.height);
            boolean corner = (west || east) && (north || south);
            if (corner && !source.freeTransform && !shiftFreeResize) {
                int delta = Math.abs(nextX - startScaleX) > Math.abs(nextY - startScaleY) ? nextX - startScaleX : nextY - startScaleY;
                source.scale = Math.max(5, Math.min(250, startScale + delta));
                source.scaleX = source.scaleY = -1;
            } else {
                source.scaleX = Math.max(5, Math.min(250, nextX));
                source.scaleY = Math.max(5, Math.min(250, nextY));
                source.scale = Math.max(5, Math.min(250, (source.scaleX + source.scaleY) / 2));
            }
        } else if (dragging) {
            Rectangle bounds = boundsFor(source);
            int availableX=canvas.width-bounds.width,availableY=canvas.height-bounds.height;
            int px=canvas.x+availableX*startX/100+dx,py=canvas.y+availableY*startY/100+dy;
            if(!event.isAltDown()){px=snapPosition(px,bounds.width,true,source);py=snapPosition(py,bounds.height,false,source);}
            else {snapX=snapY=guideX=guideY=-1;}
            source.x=availableX==0?0:Math.clamp((int)Math.round((px-canvas.x)*100.0/availableX),0,100);
            source.y=availableY==0?0:Math.clamp((int)Math.round((py-canvas.y)*100.0/availableY),0,100);
        }
        changeListener.run();
        repaint();
    }

    private java.awt.image.BufferedImage linuxOverlayFrame;

    @Override protected void paintComponent(Graphics graphics) {
        if (!locked || !app.multimin.backend.PlatformSupport.isPortable() || !needsTransparentOverlay() || getWidth() <= 0 || getHeight() <= 0) {
            paintComposition(graphics);
            return;
        }
        // XWayland can present between the clear and individual layer draws
        // of a transparent popup. Build a complete frame in a stable raster,
        // including its alpha, then replace the visible pixels in one draw.
        var transform = ((Graphics2D) graphics).getTransform();
        double sx = Math.abs(transform.getScaleX()), sy = Math.abs(transform.getScaleY());
        int width = Math.max(1, (int)Math.ceil(getWidth() * sx));
        int height = Math.max(1, (int)Math.ceil(getHeight() * sy));
        if (linuxOverlayFrame == null || linuxOverlayFrame.getWidth() != width || linuxOverlayFrame.getHeight() != height) {
            if (linuxOverlayFrame != null) linuxOverlayFrame.flush();
            linuxOverlayFrame = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB_PRE);
        }
        Graphics2D frame = linuxOverlayFrame.createGraphics();
        try {
            frame.setComposite(AlphaComposite.Clear);
            frame.fillRect(0, 0, width, height);
            frame.setComposite(AlphaComposite.SrcOver);
            frame.scale(sx, sy);
            paintComposition(frame);
        } finally { frame.dispose(); }
        Graphics2D destination = (Graphics2D) graphics.create();
        try {
            destination.setComposite(AlphaComposite.Src);
            destination.drawImage(linuxOverlayFrame, 0, 0, getWidth(), getHeight(), null);
        } finally { destination.dispose(); }
    }

    private void paintComposition(Graphics graphics) {
        long paintStarted = System.nanoTime();
        frameTextures.retain(view.sources);
        if (!locked) setBackground(palette.canvas());
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int margin = locked ? 0 : 34, width = locked ? getWidth() : Math.max(240, getWidth() - margin * 2);
        int height = locked ? getHeight() : Math.min(Math.max(150, getHeight() - margin * 2), width * 9 / 16);
        int x = locked ? 0 : (getWidth() - width) / 2, y = locked ? 0 : (getHeight() - height) / 2;
        canvas = new Rectangle(x, y, width, height);
        windowSurfaces.update(this,view,canvas,locked && nativePresentationAllowed,this::sourceBoundsInPanel);
        if (!locked) {
            if (!paintCachedStage(g, x, y, width, height)) drawStage(g, x, y, width, height);
        }
        else if (!hasVisibleDisplaySource()) {
            g.setColor(Color.BLACK); g.fillRect(0, 0, getWidth(), getHeight());
        }

        Graphics2D layers = (Graphics2D) g.create();
        if (locked) layers.clip(canvas); else layers.clip(Theme.round(x, y, width, height, 10));
        for (int index = view.sources.size() - 1; index >= 0; index--) {
            Source source = view.sources.get(index);
            if (!isSourceRendered(index)) continue;
            Rectangle bounds = boundsFor(source);
            paintSource(layers, source, bounds, index);
        }
        layers.dispose();

        if (!locked) {
            g.setColor(palette.isLight() ? new Color(0, 0, 0, 40) : new Color(255, 255, 255, 26));
            g.setStroke(new BasicStroke(1f));
            g.draw(Theme.round(x + 0.5f, y + 0.5f, width - 1, height - 1, 10));
        }
        if(!locked&&(guideX>=0||guideY>=0)){g.setColor(palette.accent);g.setStroke(new BasicStroke(1f));if(guideX>=0)g.drawLine(guideX,canvas.y,guideX,canvas.y+canvas.height);if(guideY>=0)g.drawLine(canvas.x,guideY,canvas.x+canvas.width,guideY);}
        g.dispose();
        lastPaintMillis = (System.nanoTime() - paintStarted) / 1_000_000.0;
        long presented = System.nanoTime();
        for (int i=0; i<view.sources.size(); i++) {
            Source source=view.sources.get(i);
            if (isSourceRendered(i) && !source.nativeCompositionActive && source.producedNanos>0 && source.lastPresentedCapture!=source.capturedFrames) {
                source.lastPresentedCapture=source.capturedFrames; source.presentedFrames++;
                source.publicationToPaintMillis=Math.max(0, (presented-source.producedNanos)/1_000_000.0);
            }
        }
        paintsInSample++;
        long now = System.nanoTime();
        long elapsed = now - paintSampleStarted;
        if (elapsed >= 1_000_000_000L) {
            measuredFps = paintsInSample * 1_000_000_000.0 / elapsed;
            paintsInSample = 0;
            paintSampleStarted = now;
        }
    }

    /** Configure-mode stage: soft shadow, rounded frame and a faint grid. */
    private void drawStage(Graphics2D g, int x, int y, int width, int height) {
        Theme.shadow(g, x, y, width, height, 10, 14, Color.BLACK, palette.isLight() ? 70 : 150);
        g.setColor(new Color(9, 10, 13)); g.fill(Theme.round(x, y, width, height, 10));
        g.setColor(new Color(255, 255, 255, 9));
        int step = Math.max(18, width / 48);
        for (int gx = x + step; gx < x + width; gx += step) for (int gy = y + step; gy < y + height; gy += step) g.fillRect(gx, gy, 1, 1);
    }

    private java.awt.image.BufferedImage stageCache;
    private String stageKey = "";

    /**
     * The stage is fourteen anti-aliased full-size fills, which dominated every configure-mode paint
     * on X11. It only changes with size, theme and canvas position, so it is rendered once and blitted.
     * HiDPI and other platforms keep drawing it directly.
     */
    private boolean paintCachedStage(Graphics2D g, int x, int y, int width, int height) {
        if (!app.multimin.backend.PlatformSupport.isLinux() || getWidth() <= 0 || getHeight() <= 0) return false;
        var transform = g.getTransform();
        if (transform.getScaleX() != 1.0 || transform.getScaleY() != 1.0 || transform.getShearX() != 0 || transform.getShearY() != 0) return false;
        int w = getWidth(), h = getHeight();
        String key = w + "x" + h + "@" + x + "," + y + "," + width + "," + height + "/" + palette.isLight() + "/" + palette.canvas().getRGB();
        if (stageCache == null || !key.equals(stageKey)) {
            if (stageCache != null) stageCache.flush();
            stageCache = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
            Graphics2D stage = stageCache.createGraphics();
            try {
                stage.setColor(palette.canvas()); stage.fillRect(0, 0, w, h);
                stage.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                drawStage(stage, x, y, width, height);
            } finally { stage.dispose(); }
            stageKey = key;
        }
        g.drawImage(stageCache, 0, 0, null);
        return true;
    }

    private void paintSource(Graphics2D g, Source source, Rectangle bounds, int index) {
        if(source.nativeCompositionActive || (source==linuxDirectSource && !isPaintingForPrint())) {
            frameTextures.release(source);return;
        }
        float alpha = Math.max(0.05f, source.opacity / 100f);
        g.setComposite(AlphaComposite.SrcOver.derive(alpha));
        Color fill;
        switch (source.kind) {
            case DISPLAY: fill = new Color(80, 91, 109); break;
            case WINDOW: fill = new Color(40, 46, 57); break;
            case IMAGE: fill = new Color(71, 83, 103); break;
            case VIDEO: fill = new Color(48, 43, 67); break;
            default: fill = new Color(47, 57, 51); break;
        }
        // Linux/macOS frames are opaque RGB and cover the whole card, so the anti-aliased
        // placeholder under them is never visible; filling it costs several ms per frame.
        boolean frameCoversCard = app.multimin.backend.PlatformSupport.isPortable() && alpha >= 0.999f && source.liveFrame != null
            && source.liveFrame.getType() == java.awt.image.BufferedImage.TYPE_INT_RGB
            && (source.kind == Source.Kind.DISPLAY || source.kind == Source.Kind.WINDOW || source.kind == Source.Kind.GAME);
        if (!frameCoversCard) {
            g.setColor(fill);
            g.fill(new RoundRectangle2D.Float(bounds.x, bounds.y, bounds.width, bounds.height, 10, 10));
        }
        if ((source.kind == Source.Kind.DISPLAY || source.kind == Source.Kind.WINDOW || source.kind == Source.Kind.GAME || source.kind == Source.Kind.IMAGE) && source.liveFrame != null) {
            Graphics2D pixels = (Graphics2D) g.create();
            var transform = pixels.getTransform();
            var physical = transform.createTransformedShape(bounds).getBounds2D();
            int px = (int)Math.round(physical.getX()), py = (int)Math.round(physical.getY());
            int pw = Math.max(1, (int)Math.round(physical.getWidth())), ph = Math.max(1, (int)Math.round(physical.getHeight()));
            // In multitask mode a window source's frame is sized to its box; display scaling
            // can still leave a pixel or two of rounding. Draw those frames 1:1 rather than
            // resampling them by a tiny fraction, which visibly blurs text.
            if (locked && Math.abs(pw - source.liveFrame.getWidth()) <= 2 && Math.abs(ph - source.liveFrame.getHeight()) <= 2
                && (source.kind == Source.Kind.WINDOW || source.kind == Source.Kind.GAME)) {
                pw = source.liveFrame.getWidth(); ph = source.liveFrame.getHeight();
            }
            boolean nativePixels = pw == source.liveFrame.getWidth() && ph == source.liveFrame.getHeight();
            if (transform.getShearX() == 0 && transform.getShearY() == 0) {
                pixels.setTransform(new java.awt.geom.AffineTransform());
            } else { px = bounds.x; py = bounds.y; pw = bounds.width; ph = bounds.height; }
            if (app.multimin.backend.PlatformSupport.isPortable()) pixels.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            pixels.setRenderingHint(RenderingHints.KEY_INTERPOLATION, nativePixels
                ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                : !locked && !app.multimin.backend.PlatformSupport.isLinux() ? RenderingHints.VALUE_INTERPOLATION_BICUBIC : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            Image scaled = !nativePixels && !locked ? frameTextures.scaledImage(source,pw,ph) : null;
            pixels.drawImage(scaled != null ? scaled : (locked && app.multimin.backend.PlatformSupport.isPortable() || app.multimin.backend.PlatformSupport.isLinux())
                ? source.liveFrame : frameTextures.imageFor(source, getGraphicsConfiguration()), px, py, pw, ph, null);
            pixels.dispose();
        } else if (source.kind == Source.Kind.DISPLAY) {
            if (source.liveFrame != null) {
                g.drawImage(source.liveFrame, bounds.x, bounds.y, bounds.width, bounds.height, null);
            } else {
                int inset = Math.max(22, bounds.width / 14);
                g.setColor(new Color(209, 215, 220));
                g.fillRoundRect(bounds.x + inset, bounds.y + inset, bounds.width - inset * 2, bounds.height - inset * 2, 8, 8);
                g.setColor(new Color(188, 196, 202));
                g.fillRoundRect(bounds.x + inset, bounds.y + inset, bounds.width - inset * 2, Math.max(20, bounds.height / 11), 8, 8);
            }
        } else if (!locked) {
            // Configure-mode placeholder: tinted card with a centred type badge.
            Color kind = SourceCellRenderer.kindColor(source.kind);
            g.setPaint(new GradientPaint(bounds.x, bounds.y, Palette.blend(new Color(22, 25, 31), kind, 0.20f), bounds.x, bounds.y + bounds.height, Palette.blend(new Color(16, 18, 23), kind, 0.08f)));
            g.fill(Theme.round(bounds.x, bounds.y, bounds.width, bounds.height, 8));
            Graphics2D stripes = (Graphics2D) g.create(); stripes.clip(bounds); stripes.setColor(new Color(255, 255, 255, 7)); stripes.setStroke(new BasicStroke(6f));
            for (int d = -bounds.height; d < bounds.width; d += 22) stripes.drawLine(bounds.x + d, bounds.y + bounds.height, bounds.x + d + bounds.height, bounds.y);
            stripes.dispose();
            int cx = bounds.x + bounds.width / 2, cy = bounds.y + bounds.height / 2;
            g.setColor(Palette.blend(new Color(20, 23, 28), kind, 0.35f)); g.fillOval(cx - 22, cy - 34, 44, 44);
            new VectorIcon(VectorIcon.forSource(source.kind), 20, Color.WHITE).paintIcon(this, g, cx - 10, cy - 22);
            g.setFont(Theme.semibold(13f)); g.setColor(new Color(236, 239, 244));
            FontMetrics m = g.getFontMetrics(); String label = source.name;
            g.drawString(label, cx - m.stringWidth(label) / 2, cy + 28);
            if (guiHelpers) { g.setFont(Theme.regular(11f)); g.setColor(new Color(160, 168, 182)); m = g.getFontMetrics(); String sub = source.kind.label + " · waiting for frames"; g.drawString(sub, cx - m.stringWidth(sub) / 2, cy + 46); }
        } else {
            new VectorIcon(VectorIcon.forSource(source.kind), 14, Color.WHITE).paintIcon(this, g, bounds.x + 16, bounds.y + 15);
            g.setColor(Color.WHITE); g.setFont(getFont().deriveFont(Font.BOLD, 12f));
            g.drawString(source.name, bounds.x + 38, bounds.y + 27);
            g.setFont(getFont().deriveFont(9f)); g.setColor(new Color(185, 192, 203));
            if(guiHelpers)g.drawString(source.kind.label, bounds.x + 17, bounds.y + 43);
        }
        g.setComposite(AlphaComposite.SrcOver);
        if (!locked && index == selectedIndex) {
            g.setColor(Theme.withAlpha(palette.accent, 40)); g.setStroke(new BasicStroke(6f)); g.drawRect(bounds.x, bounds.y, bounds.width, bounds.height);
            g.setColor(palette.accent); g.setStroke(new BasicStroke(1.6f)); g.drawRect(bounds.x, bounds.y, bounds.width, bounds.height);
            int size = 9; int cx = bounds.x + bounds.width / 2, cy = bounds.y + bounds.height / 2;
            int[][] points = {{bounds.x, bounds.y}, {cx, bounds.y}, {bounds.x + bounds.width, bounds.y}, {bounds.x + bounds.width, cy},
                {bounds.x + bounds.width, bounds.y + bounds.height}, {cx, bounds.y + bounds.height}, {bounds.x, bounds.y + bounds.height}, {bounds.x, cy}};
            for (int[] point : points) {
                g.setColor(Color.WHITE); g.fill(Theme.round(point[0] - size / 2f, point[1] - size / 2f, size, size, 3));
                g.setColor(palette.accent); g.setStroke(new BasicStroke(1.5f)); g.draw(Theme.round(point[0] - size / 2f, point[1] - size / 2f, size, size, 3));
            }
        }
    }

    /** Window/image-only compositions already paint a solid background. */
    public boolean needsTransparentOverlay() { return hasVisibleDisplaySource(); }

    private boolean hasVisibleDisplaySource() {
        for (int index = 0; index < view.sources.size(); index++) {
            Source source = view.sources.get(index);
            if (source.visible && source.kind == Source.Kind.DISPLAY) return true;
        }
        return false;
    }
}
