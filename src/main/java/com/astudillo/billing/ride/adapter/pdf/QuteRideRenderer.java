package com.astudillo.billing.ride.adapter.pdf;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.ride.application.RideRenderer;
import com.astudillo.billing.ride.application.RideRenderFailure;
import com.astudillo.billing.ride.domain.RideView;
import io.quarkus.qute.CheckedTemplate;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.openpdf.pdf.ITextRenderer;
import org.openpdf.pdf.ITextUserAgent;
import org.openpdf.resource.ImageResource;
import org.openpdf.simple.extend.XhtmlCssOnlyNamespaceHandler;
import org.openpdf.text.pdf.BaseFont;
import org.xml.sax.InputSource;

/** Repository-owned, offline HTML-to-PDF renderer. No request-supplied markup, URLs or fonts. */
@ApplicationScoped
public class QuteRideRenderer implements RideRenderer {
    @CheckedTemplate(basePath="ride")
    public static class Templates {
        public static native TemplateInstance document(RideView view);
    }

    @Override public Uni<byte[]> render(FiscalDocument document,byte[] authorizationWrapper,byte[] signedReceipt){
        byte[] wrapper=authorizationWrapper.clone(),signed=signedReceipt.clone();
        return VertxContextSupport.executeBlocking(()->renderOnWorker(document,wrapper,signed));
    }

    private byte[] renderOnWorker(FiscalDocument document,byte[] wrapper,byte[] signed){
        var evidence=AuthorizedRideEvidence.verify(document,wrapper,signed);
        try{
            var view=RideViewMapper.map(document,evidence,AccessKeyBarcode.dataUri(document.identity().accessKey()));
            var html=Templates.document(view).render();
            // Parse trusted XHTML with external entities and resource loading disabled.
            var factory=DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            var dom=factory.newDocumentBuilder().parse(new InputSource(new StringReader(html)));
            var renderer=new ITextRenderer();
            var defaultStyle=XhtmlCssOnlyNamespaceHandler.class.getResource("/resources/css/XhtmlNamespaceHandler.css");
            if(defaultStyle==null)throw forbiddenResource();
            String defaultStyleUri=defaultStyle.toExternalForm();
            renderer.getSharedContext().setUserAgentCallback(new ITextUserAgent(
                    renderer.getOutputDevice(),renderer.getSharedContext().getDotsPerPixel()){
                @Override public String resolveURI(String uri){
                    if(uri==null||uri.isEmpty()||view.barcodeDataUri().equals(uri)||defaultStyleUri.equals(uri))return uri;
                    throw forbiddenResource();
                }
                @Override public ImageResource getImageResource(String uri){
                    if(!view.barcodeDataUri().equals(uri))throw forbiddenResource();
                    return super.getImageResource(uri);
                }
                @Override protected InputStream resolveAndOpenStream(String uri){return openStream(uri);}
                @Override protected InputStream openStream(String uri){
                    // Built-in CSS in the pinned renderer jar, never a document-supplied URL.
                    if(defaultStyleUri.equals(uri))return XhtmlCssOnlyNamespaceHandler.class
                            .getResourceAsStream("/resources/css/XhtmlNamespaceHandler.css");
                    throw forbiddenResource();
                }
            });
            addFont(renderer,"LiberationSans-Regular.ttf");
            addFont(renderer,"LiberationSans-Bold.ttf");
            renderer.setDocument(dom,null);
            renderer.layout();
            var bytes=new ByteArrayOutputStream();
            renderer.createPDF(bytes);
            return bytes.toByteArray();
        }catch(RideRenderFailure failure){throw failure;}
        catch(Exception failure){throw new RideRenderFailure(RideRenderFailure.Kind.RENDER_FAILED);}
    }

    private static void addFont(ITextRenderer renderer,String name) throws Exception{
        try(var stream=QuteRideRenderer.class.getResourceAsStream("/ride/fonts/"+name)){
            if(stream==null)throw new IOException("Bundled font unavailable.");
            var font=BaseFont.createFont(name,BaseFont.IDENTITY_H,BaseFont.EMBEDDED,false,stream.readAllBytes(),null);
            renderer.getFontResolver().addFont(font,"ride/fonts/"+name,"Liberation Sans");
        }
    }
    private static RideRenderFailure forbiddenResource(){
        return new RideRenderFailure(RideRenderFailure.Kind.RENDER_FAILED);
    }
}
