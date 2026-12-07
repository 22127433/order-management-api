package com.example.ordermanagement.product;

import static org.assertj.core.api.Assertions.*;
import com.example.ordermanagement.common.BadRequestException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ProductImageTest {
    @Test void decodesActualPixelsRatherThanTrustingContentType() throws Exception {
        var output=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(4,3,BufferedImage.TYPE_INT_RGB),"png",output);
        assertThat(ProductImageService.validate(output.toByteArray()).getWidth()).isEqualTo(4);
    }
    @Test void rejectsHtmlEmptyOversizedAndHugeDimensions() throws Exception {
        assertThatThrownBy(()->ProductImageService.validate("<html>bad</html>".getBytes())).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(()->ProductImageService.validate(new byte[0])).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(()->ProductImageService.validate(new byte[5*1024*1024+1])).isInstanceOf(BadRequestException.class);
        var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(4097,1,BufferedImage.TYPE_INT_RGB),"png",out);
        assertThatThrownBy(()->ProductImageService.validate(out.toByteArray())).isInstanceOf(BadRequestException.class);
    }
}
