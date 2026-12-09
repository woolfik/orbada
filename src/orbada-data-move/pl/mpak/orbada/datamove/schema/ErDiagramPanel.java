package pl.mpak.orbada.datamove.schema;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.swing.JComponent;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import pl.mpak.orbada.datamove.schema.ErDiagram.Box;
import pl.mpak.orbada.datamove.schema.ErDiagram.Link;
import pl.mpak.orbada.datamove.schema.ErDiagram.Row;

/**
 * ORBADA (I3): rysowanie diagramu ER - przeciaganie tabel myszka, powiekszanie (Ctrl + kolko), zaznaczenie tabeli
 * z podswietleniem jej kluczy, podpowiedzi z opisem tabeli i klucza. Kolory jasne / ciemne wg wygladu.
 */
public class ErDiagramPanel extends JComponent {

  private static final long serialVersionUID = 1L;

  public static final Font FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 12);

  private ErDiagram diagram;
  private double zoom = 1.0;
  private Box selected;
  private Box dragged;
  private int dragDx;
  private int dragDy;
  private boolean dark;
  private Runnable selectionListener;

  public ErDiagramPanel() {
    setFont(FONT);
    setOpaque(true);
    setToolTipText("");
    MouseAdapter mouse = new MouseAdapter() {
      @Override
      public void mousePressed(MouseEvent e) {
        if (diagram == null) {
          return;
        }
        int x = unzoom(e.getX());
        int y = unzoom(e.getY());
        Box b = diagram.boxAt(x, y);
        select(b);
        if (b != null && SwingUtilities.isLeftMouseButton(e)) {
          dragged = b;
          dragDx = x - b.x;
          dragDy = y - b.y;
          diagram.toFront(b);
        }
        requestFocusInWindow();
      }

      @Override
      public void mouseDragged(MouseEvent e) {
        if (dragged == null) {
          return;
        }
        dragged.x = Math.max(0, unzoom(e.getX()) - dragDx);
        dragged.y = Math.max(0, unzoom(e.getY()) - dragDy);
        diagram.route();
        updateSize();
        scrollRectToVisible(new Rectangle(e.getX() - 20, e.getY() - 20, 40, 40));
        repaint();
      }

      @Override
      public void mouseReleased(MouseEvent e) {
        dragged = null;
      }

      @Override
      public void mouseWheelMoved(MouseWheelEvent e) {
        if (e.isControlDown()) {
          setZoom(zoom * (e.getWheelRotation() < 0 ? 1.15 : 1 / 1.15), e.getX(), e.getY());
        } else if (getParent() != null) {
          getParent().dispatchEvent(SwingUtilities.convertMouseEvent(ErDiagramPanel.this, e, getParent()));
        }
      }
    };
    addMouseListener(mouse);
    addMouseMotionListener(mouse);
    addMouseWheelListener(mouse);
  }

  public void setDark(boolean dark) {
    this.dark = dark;
    repaint();
  }

  public void setSelectionListener(Runnable r) {
    selectionListener = r;
  }

  /** Nowy diagram: wymiary wg czcionki i uklad automatyczny */
  public void setDiagram(ErDiagram d) {
    diagram = d;
    selected = null;
    if (d != null) {
      d.measure(measure());
      d.layout();
    }
    updateSize();
    repaint();
  }

  public ErDiagram getDiagram() {
    return diagram;
  }

  /** Ponowny uklad automatyczny */
  public void relayout() {
    if (diagram != null) {
      diagram.layout();
      updateSize();
      repaint();
    }
  }

  public Box getSelected() {
    return selected;
  }

  public void select(Box b) {
    selected = b;
    repaint();
    if (selectionListener != null) {
      selectionListener.run();
    }
  }

  /** Zaznacza tabele i przewija do niej */
  public void showBox(Box b) {
    select(b);
    if (b != null) {
      scrollRectToVisible(new Rectangle(zoomed(b.x) - 40, zoomed(b.y) - 40, zoomed(b.width) + 80, zoomed(b.height) + 80));
    }
  }

  public double getZoom() {
    return zoom;
  }

  public void setZoom(double z) {
    JViewport vp = viewport();
    if (vp != null) {
      Rectangle r = vp.getViewRect();
      setZoom(z, r.x + r.width / 2, r.y + r.height / 2);
    } else {
      setZoom(z, 0, 0);
    }
  }

  /** Zmiana skali z punktem (px, py) w tym samym miejscu okna */
  private void setZoom(double z, int px, int py) {
    z = Math.max(0.1, Math.min(3.0, z));
    JViewport vp = viewport();
    double ux = px / zoom;
    double uy = py / zoom;
    int offX = 0;
    int offY = 0;
    if (vp != null) {
      offX = px - vp.getViewPosition().x;
      offY = py - vp.getViewPosition().y;
    }
    zoom = z;
    updateSize();
    if (vp != null) {
      vp.validate();
      int nx = (int) Math.round(ux * zoom) - offX;
      int ny = (int) Math.round(uy * zoom) - offY;
      Dimension view = getPreferredSize();
      Dimension ext = vp.getExtentSize();
      nx = Math.max(0, Math.min(nx, view.width - ext.width));
      ny = Math.max(0, Math.min(ny, view.height - ext.height));
      vp.setViewPosition(new java.awt.Point(nx, ny));
    }
    repaint();
  }

  /** Skala, przy ktorej caly diagram miesci sie w oknie */
  public void fit() {
    JViewport vp = viewport();
    if (diagram == null || vp == null) {
      return;
    }
    int[] size = diagram.size();
    Dimension ext = vp.getExtentSize();
    double z = Math.min(ext.getWidth() / size[0], ext.getHeight() / size[1]);
    setZoom(Math.min(1.0, z), 0, 0);
    vp.setViewPosition(new java.awt.Point(0, 0));
  }

  private JViewport viewport() {
    return getParent() instanceof JViewport ? (JViewport) getParent() : null;
  }

  private int unzoom(int v) {
    return (int) Math.round(v / zoom);
  }

  private int zoomed(int v) {
    return (int) Math.round(v * zoom);
  }

  private void updateSize() {
    int[] size = diagram == null ? new int[] {100, 100} : diagram.size();
    setPreferredSize(new Dimension(zoomed(size[0]), zoomed(size[1])));
    revalidate();
  }

  /** Wymiary tekstu wg czcionki panelu */
  public ErDiagram.Measure measure() {
    BufferedImage img = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = img.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    final FontMetrics plain = g.getFontMetrics(getFont());
    final FontMetrics bold = g.getFontMetrics(getFont().deriveFont(Font.BOLD));
    g.dispose();
    return new ErDiagram.Measure() {
      public int width(String text, boolean b) {
        return (b ? bold : plain).stringWidth(text) + 1;
      }

      public int lineHeight() {
        return plain.getHeight() + 2;
      }
    };
  }

  // ------------------------------------------------------------------ rysowanie

  private Color color(String hex) {
    return Color.decode(hex);
  }

  public ErDiagram.Colors colors() {
    return dark ? ErDiagram.Colors.dark() : new ErDiagram.Colors();
  }

  @Override
  protected void paintComponent(Graphics graphics) {
    Graphics2D g = (Graphics2D) graphics.create();
    try {
      ErDiagram.Colors k = colors();
      g.setColor(color(k.background));
      g.fillRect(0, 0, getWidth(), getHeight());
      if (diagram == null) {
        return;
      }
      g.scale(zoom, zoom);
      paintDiagram(g, k, selected);
    } finally {
      g.dispose();
    }
  }

  /** Rysunek diagramu w skali 1 (takze do PNG) */
  public void paintDiagram(Graphics2D g, ErDiagram.Colors k, Box highlight) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    Set<Link> hot = new HashSet<Link>();
    Set<Box> near = new HashSet<Box>();
    if (highlight != null) {
      hot.addAll(diagram.linksOf(highlight));
      for (Link l : hot) {
        near.add(l.child);
        near.add(l.parent);
      }
    }
    Color line = color(k.line);
    Color hotLine = color(k.key);
    Stroke solid = new BasicStroke(1.2f);
    Stroke dashed = new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {5f, 3f}, 0f);
    Stroke thick = new BasicStroke(2.2f);
    Stroke thickDashed = new BasicStroke(2.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {6f, 4f}, 0f);
    // najpierw zwykle linie, podswietlone na wierzchu
    for (int pass = 0; pass < 2; pass++) {
      for (Link l : diagram.links) {
        boolean isHot = hot.contains(l);
        if (isHot != (pass == 1)) {
          continue;
        }
        g.setColor(isHot ? hotLine : line);
        g.setStroke(isHot ? (l.mandatory ? thick : thickDashed) : (l.mandatory ? solid : dashed));
        Path2D.Double path = new Path2D.Double();
        for (int i = 0; i < l.path.length; i += 2) {
          if (i == 0) {
            path.moveTo(l.path[i], l.path[i + 1]);
          } else {
            path.lineTo(l.path[i], l.path[i + 1]);
          }
        }
        g.draw(path);
        g.setStroke(isHot ? thick : solid);
        for (int[] seg : ErDiagram.ends(l)) {
          g.drawLine(seg[0], seg[1], seg[2], seg[3]);
        }
      }
    }
    Font plain = getFont();
    Font bold = plain.deriveFont(Font.BOLD);
    Font italic = plain.deriveFont(Font.ITALIC);
    Font small = plain.deriveFont(plain.getSize2D() - 2f);
    FontMetrics fm = g.getFontMetrics(plain);
    int lh = diagram.lineHeight();
    int base = (lh - fm.getHeight()) / 2 + fm.getAscent();
    Color text = color(k.text);
    Color muted = color(k.muted);
    Color key = color(k.key);
    for (Box b : diagram.boxes) {
      boolean sel = b == highlight;
      g.setColor(color(b.external ? k.external : k.box));
      g.fillRoundRect(b.x, b.y, b.width, b.height, 6, 6);
      if (!b.external) {
        g.setColor(color(k.header));
        g.fillRoundRect(b.x, b.y, b.width, ErDiagram.PAD + lh + 3, 6, 6);
        g.fillRect(b.x, b.y + ErDiagram.PAD + lh - 3, b.width, 3);
      }
      g.setColor(sel ? key : color(k.border));
      g.setStroke(sel ? thick : (b.external ? dashed : (near.contains(b) ? new BasicStroke(1.6f) : solid)));
      g.drawRoundRect(b.x, b.y, b.width, b.height, 6, 6);
      if (!b.external) {
        g.setStroke(solid);
        g.drawLine(b.x, b.y + ErDiagram.PAD + lh, b.x + b.width, b.y + ErDiagram.PAD + lh);
      }
      g.setFont(bold);
      g.setColor(b.external ? muted : text);
      g.drawString(b.name, b.x + ErDiagram.PAD, b.y + ErDiagram.PAD + base);
      int y = b.y + ErDiagram.PAD + 2 + lh;
      for (Row r : b.rows) {
        String m = r.marker();
        if (m.length() > 0) {
          g.setFont(small);
          g.setColor(key);
          g.drawString(m, b.x + ErDiagram.PAD, y + base);
        }
        g.setFont(r.pk ? bold : (r.notNull ? plain : italic));
        g.setColor(text);
        g.drawString(r.name, b.x + ErDiagram.PAD + diagram.markerWidth, y + base);
        g.setFont(plain);
        g.setColor(muted);
        g.drawString(r.type, b.x + b.width - ErDiagram.PAD - g.getFontMetrics().stringWidth(r.type), y + base);
        y += lh;
      }
      if (b.hidden > 0) {
        g.setFont(plain);
        g.setColor(muted);
        g.drawString(ErDiagram.hiddenText(b), b.x + ErDiagram.PAD, y + base);
      }
    }
  }

  /** Obraz calego diagramu w skali 1 (zbyt duzy - pomniejszony) */
  public BufferedImage image() {
    int[] size = diagram.size();
    double scale = 1.0;
    double pixels = (double) size[0] * size[1];
    if (pixels > 60e6) {
      scale = Math.sqrt(60e6 / pixels);
    }
    int w = Math.max(1, (int) (size[0] * scale));
    int h = Math.max(1, (int) (size[1] * scale));
    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = img.createGraphics();
    ErDiagram.Colors k = colors();
    g.setColor(color(k.background));
    g.fillRect(0, 0, w, h);
    g.scale(scale, scale);
    paintDiagram(g, k, null);
    g.dispose();
    return img;
  }

  @Override
  public String getToolTipText(MouseEvent e) {
    if (diagram == null) {
      return null;
    }
    int x = unzoom(e.getX());
    int y = unzoom(e.getY());
    Box b = diagram.boxAt(x, y);
    if (b != null) {
      StringBuilder sb = new StringBuilder("<html><b>").append(html(b.name)).append("</b>");
      if (b.comment != null && b.comment.length() > 0) {
        sb.append("<br>").append(html(b.comment));
      }
      List<Link> list = diagram.linksOf(b);
      for (int i = 0; i < list.size() && i < 25; i++) {
        sb.append("<br>").append(html(ErDiagram.linkText(list.get(i))));
      }
      if (list.size() > 25) {
        sb.append("<br>... (").append(list.size()).append(")");
      }
      return sb.toString();
    }
    Link l = diagram.linkAt(x, y, 4);
    if (l != null) {
      return "<html>" + html(ErDiagram.linkText(l));
    }
    return null;
  }

  private static String html(String s) {
    return ErDiagram.xml(s);
  }
}
