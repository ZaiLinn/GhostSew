/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.components.ContextInterface;

/**
 * Reads the views that draw the elements of the app, which are rendered either with Litho
 * or with RenderNext. Both draw their texts on the views, so a text is not a child view.
 * <p>
 * The upstream patch adds interfaces with accessors to the host classes while the app is patched.
 * This module hooks the app at runtime and cannot add methods to its classes, so the module
 * registers the host classes, methods and fields it resolved, and this class reads them with
 * reflection. Every accessor returns nothing when its host member is not registered, such as
 * when the app version does not have it.
 */
@SuppressWarnings("unused")
public final class ElementHostsPatch {

    /**
     * The host classes, methods and fields of the app, registered by the module.
     */
    public static final class Hosts {
        /** The Litho component host, the view group Litho mounts its components in. */
        public static volatile Class<?> lithoHostClass;
        /** {@code getTextContent()} of the Litho component host. */
        public static volatile Method lithoHostTextContentMethod;
        /** The Litho text content interface, such as the Litho text drawables. */
        public static volatile Class<?> textContentClass;
        /** {@code getTextItems()} of the Litho text content interface. */
        public static volatile Method textContentItemsMethod;

        /** The RenderNext paint unit interface. */
        public static volatile Class<?> paintUnitClass;
        /** {@code draw(Canvas)} of the paint unit interface. */
        public static volatile Method paintUnitDrawMethod;
        /** The method of the paint unit interface that returns its bounds, a Rect or a RectF. */
        public static volatile Method paintUnitBoundsMethod;

        /** The RenderNext paint unit owner interface. */
        public static volatile Class<?> paintUnitOwnerClass;
        /** The field of each paint unit owner that holds the paint units it draws. */
        public static final Map<Class<?>, Field> ownerUnitsFields = new ConcurrentHashMap<>();
        /** The field of each paint unit owner that holds the single paint unit it draws after its other units. */
        public static final Map<Class<?>, Field> ownerSingleUnitFields = new ConcurrentHashMap<>();

        /** The RenderNext layer class, which draws paint units in a render node. */
        public static volatile Class<?> paintUnitLayerClass;
        /** The method of the layer that returns the paint units it draws. */
        public static volatile Method layerUnitsMethod;
        /** The render node field of the layer. */
        public static volatile Field layerRenderNodeField;
        /** The owner field of the layer. */
        public static volatile Field layerOwnerField;

        /** The RenderNext background paint unit class. */
        public static volatile Class<?> backgroundPaintUnitClass;
        /** The owner field of the background paint unit. */
        public static volatile Field backgroundOwnerField;

        /** The RenderNext text paint unit class. */
        public static volatile Class<?> textPaintUnitClass;
        /** The layout field of the text paint unit. */
        public static volatile Field textLayoutField;
        /** The render node field of the text paint unit, which is cleared when its layout is replaced. */
        public static volatile Field textRenderNodeField;
        /** The method of the text paint unit that returns its text, if the app version has one. */
        public static volatile Method textGetTextMethod;

        /** The field of each image paint unit that holds the drawable it draws. */
        public static final Map<Class<?>, Field> imageDrawableFields = new ConcurrentHashMap<>();
        /** The class of the image sources of the image paint units, if the app version passes them. */
        public static volatile Class<?> imageSourceClass;

        /** The RenderNext node view interface. */
        public static volatile Class<?> nodeViewClass;
        /** The method of the node view interface that returns its node tree processor. */
        public static volatile Method nodeViewProcessorMethod;
        /** The method of the node view interface that returns the path of element keys, given its processor. */
        public static volatile Method nodeViewKeyPathMethod;

        private Hosts() {
        }
    }

    /**
     * Kept for the sources that name the interfaces of the upstream patch.
     * The host classes cannot implement them at runtime, so they are never used to read the hosts.
     */
    public interface LithoHostInterface {
    }

    public interface TextContentInterface {
    }

    public interface PaintUnitsInterface {
    }

    public interface SinglePaintUnitInterface {
    }

    public interface PaintUnitInterface {
    }

    public interface PaintUnitLayerInterface {
    }

    public interface BackgroundPaintUnitInterface {
    }

    public interface NodeViewInterface {
    }

    public interface TextPaintUnitInterface {
    }

    public interface ImagePaintUnitInterface {
    }

    /**
     * A text drawn by a view, and where it is drawn.
     *
     * @param text   The text.
     * @param bounds Where the text is drawn, relative to the view.
     * @param unit   The RenderNext paint unit that draws the text, or null if Litho draws it.
     */
    public record DrawnText(CharSequence text, Rect bounds, @Nullable Object unit) {
    }

    /**
     * An image drawn by a RenderNext view.
     *
     * @param unit     The paint unit that draws the image, see {@link #drawUnit(Object, Canvas)}.
     * @param drawable The image, or null if it is not loaded yet.
     * @param bounds   Where the image is drawn, relative to the view.
     */
    public record DrawnImage(Object unit, @Nullable Drawable drawable, Rect bounds) {
    }

    /**
     * The element that each RenderNext node tree processor draws, as the list passed it to the processor.
     */
    private static final Map<Object, byte[]> processorElements = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The RenderNext node tree processor whose method runs on the thread, such as the one that lays out the texts
     * of its element. Not cleared when the method ends, as RenderNext lays out texts only for a processor.
     */
    private static final ThreadLocal<Object> runningProcessor = new ThreadLocal<>();

    /**
     * The text context of each element, see {@link #getRunningProcessorContext()}.
     */
    private static final Map<byte[], RenderNextContext> elementContexts = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The icon of each RenderNext image source that shows an icon of the app, by the name of its type,
     * such as YTICON_OUTLINE_OVERFLOW_VERTICAL_S24.
     */
    private static final Map<Object, String> imageSourceIcons = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The image source whose icon is being loaded on the thread.
     */
    private static final ThreadLocal<Object> loadingImageSource = new ThreadLocal<>();

    /**
     * The node tree processor of each RenderNext root view. The processor keeps its root view.
     */
    private static final Map<View, WeakReference<Object>> rootViewProcessors =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Injection point.
     * The element that a RenderNext node tree processor draws from now on.
     */
    public static void setProcessorElement(Object processor, byte[] element) {
        processorElements.put(processor, element);
    }

    /**
     * Injection point.
     * The root view that a RenderNext node tree processor draws its element in.
     */
    public static void setProcessorRootView(Object processor, View rootView) {
        rootViewProcessors.put(rootView, new WeakReference<>(processor));
    }

    /**
     * RenderNext keeps the properties of the element in its native code, such as the accessibility label,
     * so the views only show what they draw. The element tells which element a root view is.
     *
     * @return The element that a RenderNext root view draws, or null if the view is not a RenderNext root view.
     */
    @Nullable
    public static byte[] getRootViewElement(@Nullable View view) {
        if (view == null) {
            return null;
        }
        WeakReference<Object> processor = rootViewProcessors.get(view);
        Object processorObject = processor == null ? null : processor.get();
        return processorObject == null ? null : processorElements.get(processorObject);
    }

    /**
     * Injection point.
     * A method of a RenderNext node tree processor runs on the thread.
     */
    public static void setRunningProcessor(Object processor) {
        runningProcessor.set(processor);
    }

    /**
     * The context of a RenderNext element, such as of a text that RenderNext lays out. RenderNext keeps
     * the components of an element in its native code, so the identifier and the path are the identifier
     * of the whole element, such as comment_thread.eml-js-fe, and not of the component that shows the text
     * as with Litho.
     */
    private static final class RenderNextContext implements ContextInterface {
        private final String identifier;
        /** If a value was read that RenderNext does not give, so what was decided with it can be wrong. */
        private volatile boolean unknownValueRead;

        RenderNextContext(String identifier) {
            this.identifier = identifier;
        }

        @Override
        public String patch_getIdentifier() {
            return identifier;
        }

        @Override
        public StringBuilder patch_getPathBuilder() {
            return new StringBuilder(identifier).append('|');
        }

        @Nullable
        @Override
        public Integer patch_getHeightConstraint() {
            unknownValueRead = true;
            return null;
        }

        @Nullable
        @Override
        public Object patch_getHorizontalCollectionSwipeProtector() {
            unknownValueRead = true;
            return null;
        }
    }

    /**
     * @return If a value that RenderNext does not give was read from the context, such as the one that tells
     *         if the element is in the Home feed. Litho gives it, so a filter can decide otherwise with Litho.
     */
    public static boolean isUnknownValueRead(@Nullable ContextInterface context) {
        return context instanceof RenderNextContext renderNextContext && renderNextContext.unknownValueRead;
    }

    /**
     * @return If the context is of a text that RenderNext lays out, see {@link #getRunningProcessorContext()}.
     */
    public static boolean isRenderNextContext(@Nullable ContextInterface context) {
        return context instanceof RenderNextContext;
    }

    /**
     * @return The context of the element that the RenderNext node tree processor running on the thread draws,
     *         or null if no processor runs on the thread or its element has no identifier.
     */
    @Nullable
    public static ContextInterface getRunningProcessorContext() {
        Object processor = runningProcessor.get();
        byte[] element = processor == null ? null : processorElements.get(processor);
        return element == null ? null : getElementContext(element);
    }

    /**
     * @return The context of a RenderNext element, with the identifier of the whole element as the identifier
     *         and the path, see {@link RenderNextContext}. Null if the element has no identifier.
     */
    @Nullable
    public static ContextInterface getElementContext(byte[] element) {
        RenderNextContext context = elementContexts.get(element);
        if (context == null) {
            String identifier = findElementIdentifier(element);
            if (identifier == null) {
                return null;
            }
            context = new RenderNextContext(identifier);
            elementContexts.put(element, context);
        }
        return context;
    }

    private static boolean isIdentifierChar(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '_' || c == '-' || c == '.';
    }

    /**
     * @return The identifier of an element, such as video_metadata.eml-fe, which is the start of the first text
     *         with a template name, such as video_metadata.eml-fe|e9138002c0b28eb4. Null if none is found.
     */
    @Nullable
    static String findElementIdentifier(byte[] element) {
        for (int index = indexOfTemplateExtension(element, 0); index >= 0;
             index = indexOfTemplateExtension(element, index + 1)) {
            int end = index + TEMPLATE_EXTENSION.length;
            while (end < element.length && isIdentifierChar(element[end])) {
                end++;
            }
            if (end >= element.length || element[end] != '|') {
                continue;
            }
            // The printable bytes after the separator, which can go on past the end of the text.
            int printableEnd = end + 1;
            while (printableEnd < element.length
                    && element[printableEnd] >= 0x20 && element[printableEnd] < 0x7f) {
                printableEnd++;
            }
            // The byte before a text is its length, which can be a letter or a digit,
            // so the start of the text is the first one whose length ends the text after the separator.
            int start = index;
            while (start > 0 && isIdentifierChar(element[start - 1])) {
                start--;
            }
            for (int textStart = start; textStart <= index; textStart++) {
                if (textStart > 0) {
                    int textEnd = textStart + (element[textStart - 1] & 0xff);
                    if (textEnd > end && textEnd <= printableEnd) {
                        start = textStart;
                        break;
                    }
                }
            }
            return new String(element, start, end - start, StandardCharsets.US_ASCII);
        }
        return null;
    }

    private static final byte[] TEMPLATE_EXTENSION = ".eml".getBytes(StandardCharsets.US_ASCII);

    private static int indexOfTemplateExtension(byte[] bytes, int from) {
        outer:
        for (int i = from, last = bytes.length - TEMPLATE_EXTENSION.length; i <= last; i++) {
            for (int j = 0; j < TEMPLATE_EXTENSION.length; j++) {
                if (bytes[i + j] != TEMPLATE_EXTENSION[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    // region Host access.

    @Nullable
    private static Object invoke(@Nullable Method method, @Nullable Object object, Object... args) {
        if (method == null || object == null) {
            return null;
        }
        try {
            return method.invoke(object, args);
        } catch (Throwable ex) {
            Logger.printException(() -> "ElementHostsPatch: " + method + " failure", ex);
            return null;
        }
    }

    @Nullable
    private static Object read(@Nullable Field field, @Nullable Object object) {
        if (field == null || object == null) {
            return null;
        }
        try {
            return field.get(object);
        } catch (Throwable ex) {
            Logger.printException(() -> "ElementHostsPatch: " + field + " failure", ex);
            return null;
        }
    }

    private static void write(@Nullable Field field, @Nullable Object object, @Nullable Object value) {
        if (field == null || object == null) {
            return;
        }
        try {
            field.set(object, value);
        } catch (Throwable ex) {
            Logger.printException(() -> "ElementHostsPatch: " + field + " failure", ex);
        }
    }

    /**
     * @return If the object is a Litho component host.
     */
    public static boolean isLithoHost(@Nullable Object object) {
        Class<?> hostClass = Hosts.lithoHostClass;
        return object != null && hostClass != null && hostClass.isInstance(object);
    }

    /**
     * @return If the object is a view or a layer that draws paint units.
     */
    private static boolean isPaintUnitsOwner(@Nullable Object object) {
        if (object == null) {
            return false;
        }
        Class<?> type = object.getClass();
        if (Hosts.ownerUnitsFields.containsKey(type) || Hosts.ownerSingleUnitFields.containsKey(type)) {
            return true;
        }
        Class<?> layerClass = Hosts.paintUnitLayerClass;
        return layerClass != null && layerClass.isInstance(object) && Hosts.layerUnitsMethod != null;
    }

    private static boolean isPaintUnit(@Nullable Object object) {
        Class<?> unitClass = Hosts.paintUnitClass;
        return object != null && unitClass != null && unitClass.isInstance(object);
    }

    private static boolean isTextPaintUnit(@Nullable Object object) {
        Class<?> unitClass = Hosts.textPaintUnitClass;
        return object != null && unitClass != null && unitClass.isInstance(object);
    }

    private static boolean isImagePaintUnit(@Nullable Object object) {
        return object != null && Hosts.imageDrawableFields.containsKey(object.getClass());
    }

    private static boolean isBackgroundPaintUnit(@Nullable Object object) {
        Class<?> unitClass = Hosts.backgroundPaintUnitClass;
        return object != null && unitClass != null && unitClass.isInstance(object);
    }

    private static boolean isLayer(@Nullable Object object) {
        Class<?> layerClass = Hosts.paintUnitLayerClass;
        return object != null && layerClass != null && layerClass.isInstance(object);
    }

    /**
     * @return If the object is a view that draws the components of an element: a Litho component host,
     *         or a RenderNext view. RenderNext draws an element with a view group for each node, as Litho
     *         does with its hosts, and draws the texts and the images of the node as paint units.
     */
    public static boolean isElementHost(@Nullable Object object) {
        return isLithoHost(object) || (object instanceof View && isPaintUnitsOwner(object));
    }

    /**
     * @return If the object is a RenderNext view, see {@link #isElementHost(Object)}.
     */
    public static boolean isRenderNextView(@Nullable Object object) {
        return isElementHost(object) && !isLithoHost(object);
    }

    /**
     * @return If the object is a RenderNext image paint unit, such as a thumbnail, an avatar or an icon.
     */
    public static boolean isImagePaintUnitObject(@Nullable Object object) {
        return isImagePaintUnit(object);
    }

    /**
     * @return The path of element keys of the node a RenderNext node view draws. Null if the view is not
     *         a RenderNext node view, or the app version has no key paths.
     */
    @Nullable
    public static String getElementKeyPath(@Nullable View view) {
        Class<?> nodeViewClass = Hosts.nodeViewClass;
        if (view == null || nodeViewClass == null || !nodeViewClass.isInstance(view)) {
            return null;
        }
        Object processor = invoke(Hosts.nodeViewProcessorMethod, view);
        if (processor == null) {
            return null;
        }
        Object keyPath = invoke(Hosts.nodeViewKeyPathMethod, view, processor);
        return keyPath instanceof String path ? path : null;
    }

    /**
     * @return The RenderNext root view of a node view, which draws the element,
     *         or null if the view is not drawn by RenderNext.
     */
    @Nullable
    public static View getRootView(View view) {
        if (!isPaintUnitsOwner(view)) {
            return null;
        }
        View root = view;
        while (root.getParent() instanceof View parent && isPaintUnitsOwner(parent)) {
            root = parent;
        }
        return root;
    }

    /**
     * @return The texts of a Litho text content, such as a Litho text drawable,
     *         or null if the object is not a Litho text content.
     */
    @Nullable
    private static List<CharSequence> getTextItems(@Nullable Object textContent) {
        Class<?> contentClass = Hosts.textContentClass;
        if (textContent == null || contentClass == null || !contentClass.isInstance(textContent)) {
            return null;
        }
        Object items = invoke(Hosts.textContentItemsMethod, textContent);
        if (!(items instanceof List<?> list)) {
            return null;
        }
        List<CharSequence> texts = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof CharSequence text) {
                texts.add(text);
            }
        }
        return texts;
    }

    @Nullable
    private static List<CharSequence> getLithoHostTexts(View host) {
        Object textContent = invoke(Hosts.lithoHostTextContentMethod, host);
        return getTextItems(textContent);
    }

    /**
     * @return The texts drawn by the view itself, not by its child views: the texts of
     *         a Litho component host, or of the paint units of a RenderNext view.
     *         Empty if the view draws no texts.
     */
    public static List<CharSequence> getTexts(@Nullable View view) {
        if (view == null) {
            return Collections.emptyList();
        }
        if (isLithoHost(view)) {
            List<CharSequence> texts = getLithoHostTexts(view);
            return texts != null ? texts : Collections.emptyList();
        }
        if (isPaintUnitsOwner(view)) {
            List<CharSequence> texts = new ArrayList<>();
            forEachDrawnUnit(view, unit -> {
                CharSequence text = getTextOfUnit(unit);
                if (text != null) {
                    texts.add(text);
                }
            });
            return texts;
        }
        return Collections.emptyList();
    }

    /**
     * @return The texts drawn by the view itself, not by its child views, and where they are drawn.
     *         Empty if the view draws no texts. See {@link #getTexts(View)}.
     */
    public static List<DrawnText> getDrawnTexts(@Nullable View view) {
        if (view == null) {
            return Collections.emptyList();
        }
        if (isLithoHost(view)) {
            List<CharSequence> texts = getLithoHostTexts(view);
            if (texts == null || texts.isEmpty()) {
                return Collections.emptyList();
            }
            List<DrawnText> drawnTexts = new ArrayList<>(texts.size());
            for (CharSequence text : texts) {
                if (text != null) {
                    drawnTexts.add(new DrawnText(text, new Rect(0, 0, view.getWidth(), view.getHeight()), null));
                }
            }
            return drawnTexts;
        }
        if (isPaintUnitsOwner(view)) {
            List<DrawnText> drawnTexts = new ArrayList<>();
            forEachDrawnUnit(view, unit -> {
                CharSequence text = getTextOfUnit(unit);
                if (text != null) {
                    drawnTexts.add(new DrawnText(text, getBounds(view, unit), unit));
                }
            });
            return drawnTexts;
        }
        return Collections.emptyList();
    }

    @Nullable
    private static CharSequence getTextOfUnit(@Nullable Object unit) {
        if (!isTextPaintUnit(unit)) {
            return null;
        }
        Method getText = Hosts.textGetTextMethod;
        if (getText != null) {
            Object text = invoke(getText, unit);
            return text instanceof CharSequence sequence ? sequence : null;
        }
        Object layout = read(Hosts.textLayoutField, unit);
        return layout instanceof Layout textLayout ? textLayout.getText() : null;
    }

    /**
     * Injection point.
     * Called when the icon of an image source is loaded, before {@link #setLoadingIcon(Object)}.
     */
    public static void setLoadingImageSource(Object source) {
        loadingImageSource.set(source);
    }

    /**
     * Injection point.
     *
     * @param iconType The type of the icon of the image source that is loaded, whose name is the icon.
     */
    public static void setLoadingIcon(@Nullable Object iconType) {
        Object source = loadingImageSource.get();
        loadingImageSource.remove();
        if (source != null && iconType != null) {
            imageSourceIcons.put(source, iconType.toString());
        }
    }

    /**
     * @return The image sources of an image paint unit, such as the current and the next image.
     */
    private static List<Object> getImageSources(Object unit) {
        Class<?> sourceClass = Hosts.imageSourceClass;
        if (sourceClass == null) {
            return Collections.emptyList();
        }
        List<Object> sources = new ArrayList<>();
        for (Class<?> type = unit.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                Object value = read(field, unit);
                if (value == null) {
                    continue;
                }
                if (sourceClass.isInstance(value)) {
                    sources.add(value);
                    continue;
                }
                // An image that has its sources, such as the current and the next image.
                for (Class<?> valueType = value.getClass(); valueType != null && valueType != Object.class;
                     valueType = valueType.getSuperclass()) {
                    for (Method getter : valueType.getDeclaredMethods()) {
                        if (getter.getParameterCount() != 0
                                || !Modifier.isPublic(getter.getModifiers())
                                || Modifier.isStatic(getter.getModifiers())
                                || !sourceClass.isAssignableFrom(getter.getReturnType())) {
                            continue;
                        }
                        getter.setAccessible(true);
                        Object source = invoke(getter, value);
                        if (source != null) {
                            sources.add(source);
                        }
                    }
                }
            }
        }
        return sources;
    }

    /**
     * @return The names of the icon types of an image paint unit, such as YTICON_OUTLINE_OVERFLOW_VERTICAL_S24.
     *         Empty if the image is not an icon of the app, such as a thumbnail, or not loaded yet.
     */
    public static List<String> getImageIcons(Object unit) {
        if (!isImagePaintUnit(unit)) {
            return Collections.emptyList();
        }
        List<String> icons = new ArrayList<>();
        for (Object source : getImageSources(unit)) {
            String icon = source != null ? imageSourceIcons.get(source) : null;
            if (icon != null) {
                icons.add(icon);
            }
        }
        return icons;
    }

    /**
     * @return The images drawn by a RenderNext view itself, not by its child views, and where they are drawn.
     *         Empty if the view is not a RenderNext view, as Litho shows its images with child views.
     */
    public static List<DrawnImage> getDrawnImages(@Nullable View view) {
        if (view == null || !isPaintUnitsOwner(view)) {
            return Collections.emptyList();
        }
        List<DrawnImage> drawnImages = new ArrayList<>();
        forEachDrawnUnit(view, unit -> {
            if (isImagePaintUnit(unit)) {
                Object drawable = read(Hosts.imageDrawableFields.get(unit.getClass()), unit);
                drawnImages.add(new DrawnImage(unit, drawable instanceof Drawable image ? image : null,
                        getBounds(view, unit)));
            }
        });
        return drawnImages;
    }

    /** The background of a text, such as of a badge, is at most this many times as tall as the text. */
    private static final int MAX_BACKGROUND_HEIGHT_OF_TEXT = 2;

    /**
     * @return Where a text is drawn with its background, such as the duration badge of a thumbnail,
     *         relative to the view. RenderNext draws the background of a text, and the icons on it,
     *         as other paint units, which contain the text. A Litho component host draws the text and
     *         its background in the whole host, so the bounds of the text are returned.
     */
    public static Rect getTextBackgroundBounds(View view, DrawnText text) {
        Rect bounds = new Rect(text.bounds());
        Rect textBounds = text.bounds();
        if (textBounds.isEmpty()) {
            return bounds;
        }
        for (Object unit : getDrawnUnits(view)) {
            if (isTextPaintUnit(unit) || isImagePaintUnit(unit)) {
                continue;
            }
            Rect unitBounds = getBounds(view, unit);
            if (unitBounds.contains(textBounds)
                    && unitBounds.height() <= textBounds.height() * MAX_BACKGROUND_HEIGHT_OF_TEXT) {
                bounds.union(unitBounds);
            }
        }
        return bounds;
    }

    /**
     * @return The paint units drawn by a RenderNext view itself, not by its child views, in drawing order,
     *         such as its texts, images and backgrounds. The paint units of its layers are included,
     *         not the layers. Empty if the view is not a RenderNext view.
     */
    public static List<Object> getDrawnUnits(@Nullable View view) {
        if (view == null || !isPaintUnitsOwner(view)) {
            return Collections.emptyList();
        }
        List<Object> drawnUnits = new ArrayList<>();
        forEachDrawnUnit(view, drawnUnits::add);
        return drawnUnits;
    }

    /**
     * @return If the RenderNext view still draws the paint unit itself.
     */
    public static boolean isDrawnBy(@Nullable View view, Object unit) {
        return view != null && isPaintUnitsOwner(view) && isDrawnBy(view, unit);
    }

    /**
     * Draws a paint unit of a RenderNext view where its bounds are, so the canvas must start
     * where the view starts. Does nothing if the object is not a paint unit.
     * A paint unit inside a layer also draws in the coordinates of the view: a layer records its paint units
     * in its own render node, moved back by the position of the layer, and draws the render node there.
     */
    public static void drawUnit(Object unit, Canvas canvas) {
        if (isPaintUnit(unit)) {
            invoke(Hosts.paintUnitDrawMethod, unit, canvas);
        }
    }

    /**
     * @return The layout of a RenderNext text paint unit, or null if the object is not a text paint unit
     *         or has no text yet.
     */
    @Nullable
    public static Layout getTextLayout(@Nullable Object unit) {
        if (!isTextPaintUnit(unit)) {
            return null;
        }
        Object layout = read(Hosts.textLayoutField, unit);
        return layout instanceof Layout textLayout ? textLayout : null;
    }

    /**
     * Sets the layout a RenderNext text paint unit draws, such as a layout of another text with the same size.
     * Does nothing if the object is not a text paint unit. The view that draws the paint unit must be invalidated.
     * RenderNext sets the layout again when it lays out the text again.
     */
    public static void setTextLayout(@Nullable Object unit, Layout layout) {
        if (!isTextPaintUnit(unit)) {
            return;
        }
        write(Hosts.textLayoutField, unit, layout);
        // The text is recorded once in a render node, which is recorded again only once cleared.
        write(Hosts.textRenderNodeField, unit, null);
    }

    /**
     * Draws another text in place of the text of a RenderNext text paint unit, laid out with the same paint
     * and in the same width and number of lines, until RenderNext lays out the text again.
     * RenderNext lays out its elements in its native code, so a text can't be laid out bigger than it was.
     * Must be called on the main thread.
     *
     * @param view   The view that draws the paint unit, which is invalidated.
     * @param layout The current layout of the paint unit, see {@link #getTextLayout(Object)}.
     * @return If the text was replaced. Not replaced if the new text does not fit, and is cut with an ellipsis
     *         while the text was not, or if RenderNext laid out the paint unit again meanwhile.
     */
    public static boolean replaceText(View view, Object unit, Layout layout, CharSequence newText) {
        final int lineCount = layout.getLineCount();
        Layout newLayout = StaticLayout.Builder.obtain(newText, 0, newText.length(), layout.getPaint(), layout.getWidth())
                .setAlignment(layout.getAlignment())
                .setLineSpacing(layout.getSpacingAdd(), layout.getSpacingMultiplier())
                .setIncludePad(layout.getTopPadding() != 0 || layout.getBottomPadding() != 0)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setMaxLines(lineCount)
                .build();
        if ((isEllipsized(newLayout) && !isEllipsized(layout)) || getTextLayout(unit) != layout) {
            return false;
        }
        setTextLayout(unit, newLayout);
        view.invalidate();
        return true;
    }

    private static boolean isEllipsized(Layout layout) {
        for (int line = 0, count = layout.getLineCount(); line < count; line++) {
            if (layout.getEllipsisCount(line) > 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Calls the action for every text drawn by the RenderNext views of the elements, with the view that draws it,
     * including the views that are not attached, such as the recycled views of lists.
     * Must be called on the main thread.
     */
    public static void forEachRenderNextDrawnText(BiConsumer<View, DrawnText> action) {
        List<View> rootViews;
        synchronized (rootViewProcessors) {
            rootViews = new ArrayList<>(rootViewProcessors.keySet());
        }
        for (View rootView : rootViews) {
            forEachDrawnText(rootView, action);
        }
    }

    private static void forEachDrawnText(View view, BiConsumer<View, DrawnText> action) {
        if (isPaintUnitsOwner(view)) {
            for (DrawnText text : getDrawnTexts(view)) {
                action.accept(view, text);
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                forEachDrawnText(group.getChildAt(i), action);
            }
        }
    }

    /**
     * @return The view that draws a RenderNext background paint unit,
     *         or null if the object is not such a paint unit or no view draws it.
     */
    @Nullable
    public static View getBackgroundView(@Nullable Object unit) {
        Object owner = isBackgroundPaintUnit(unit) ? read(Hosts.backgroundOwnerField, unit) : null;
        while (isLayer(owner)) {
            owner = read(Hosts.layerOwnerField, owner);
        }
        return owner instanceof View view ? view : null;
    }

    /**
     * Draws a RenderNext view again with its layers, which otherwise keep what they have drawn.
     */
    public static void invalidateWithLayers(View view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isPaintUnitsOwner(view)) {
            forEachLayer(view, (layer, renderNode) -> renderNode.discardDisplayList());
        }
        view.invalidate();
    }

    /**
     * @return The bounds of the biggest background that a RenderNext view draws itself, relative to the view,
     *         such as of a card without its margins. The whole view if it draws no background.
     */
    public static Rect getBackgroundBounds(View view) {
        Rect biggest = new Rect();
        for (Object unit : getDrawnUnits(view)) {
            if (isBackgroundPaintUnit(unit)) {
                Rect bounds = getBounds(view, unit);
                if (bounds.width() * bounds.height() > biggest.width() * biggest.height()) {
                    biggest = bounds;
                }
            }
        }
        return biggest.isEmpty() ? new Rect(0, 0, view.getWidth(), view.getHeight()) : biggest;
    }

    /**
     * Sets the outline of the layers of a RenderNext view that have the bounds, such as the rounded corners
     * of a card. RenderNext sets its own outline again when it lays out the layers.
     */
    public static void setLayerOutline(View view, Rect bounds, Outline outline) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isPaintUnitsOwner(view)) {
            forEachLayer(view, (layer, renderNode) -> {
                if (!renderNode.getClipToOutline()) {
                    return;
                }
                // The bounds can differ by a rounded pixel.
                Rect layerBounds = getBounds(view, layer);
                if (Math.abs(layerBounds.left - bounds.left) <= 1 && Math.abs(layerBounds.top - bounds.top) <= 1
                        && Math.abs(layerBounds.right - bounds.right) <= 1
                        && Math.abs(layerBounds.bottom - bounds.bottom) <= 1) {
                    renderNode.setOutline(outline);
                }
            });
        }
    }

    /**
     * @return The bounds of a paint unit, relative to the view that draws it.
     *         The whole view if the paint unit has no bounds in this app version.
     */
    public static Rect getBounds(View view, Object unit) {
        Rect bounds = null;
        if (isPaintUnit(unit)) {
            Object value = invoke(Hosts.paintUnitBoundsMethod, unit);
            if (value instanceof Rect rect) {
                bounds = rect;
            } else if (value instanceof RectF rectF) {
                bounds = new Rect();
                rectF.roundOut(bounds);
            }
        }
        return bounds != null
                ? new Rect(bounds)
                : new Rect(0, 0, view.getWidth(), view.getHeight());
    }

    /**
     * @return The paint units drawn by a RenderNext view or layer, in drawing order, or null if none.
     */
    @Nullable
    private static List<?> getPaintUnits(Object owner) {
        List<?> units;
        if (isLayer(owner)) {
            Object value = invoke(Hosts.layerUnitsMethod, owner);
            units = value instanceof List<?> list ? list : null;
        } else {
            Object value = read(Hosts.ownerUnitsFields.get(owner.getClass()), owner);
            units = value instanceof List<?> list ? list : null;
        }

        Field singleField = Hosts.ownerSingleUnitFields.get(owner.getClass());
        if (singleField == null) {
            return units;
        }
        Object unit = read(singleField, owner);
        if (unit == null) {
            return units;
        }
        if (units == null || units.isEmpty()) {
            return Collections.singletonList(unit);
        }
        List<Object> allUnits = new ArrayList<>(units.size() + 1);
        allUnits.addAll(units);
        allUnits.add(unit);
        return allUnits;
    }

    /**
     * Calls the action for every paint unit drawn by a RenderNext view or layer, in drawing order.
     * The paint units of the layers are given, which have bounds relative to the view too, and not the layers.
     */
    private static void forEachDrawnUnit(Object owner, Consumer<Object> action) {
        List<?> units = getPaintUnits(owner);
        if (units == null) {
            return;
        }
        for (Object unit : units) {
            if (isPaintUnitsOwner(unit)) {
                forEachDrawnUnit(unit, action);
            } else if (unit != null) {
                action.accept(unit);
            }
        }
    }

    /**
     * Calls the action for every layer of a RenderNext view or layer that is drawn in a render node.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static void forEachLayer(Object owner, BiConsumer<Object, RenderNode> action) {
        List<?> units = getPaintUnits(owner);
        if (units == null) {
            return;
        }
        for (Object unit : units) {
            if (isLayer(unit)) {
                Object node = read(Hosts.layerRenderNodeField, unit);
                if (node instanceof RenderNode renderNode) {
                    action.accept(unit, renderNode);
                }
            }
            if (isPaintUnitsOwner(unit)) {
                forEachLayer(unit, action);
            }
        }
    }

    private static boolean isDrawnBy(Object owner, Object unit) {
        List<?> units = getPaintUnits(owner);
        if (units == null) {
            return false;
        }
        for (Object item : units) {
            if (item == unit || (isPaintUnitsOwner(item) && isDrawnBy(item, unit))) {
                return true;
            }
        }
        return false;
    }

    // endregion
}
