package com.insuranceops.legacy;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.ws.config.annotation.WsConfigurer;
import org.springframework.ws.server.EndpointInterceptor;
import org.springframework.ws.soap.server.endpoint.interceptor.PayloadValidatingInterceptor;
import org.springframework.ws.wsdl.wsdl11.DefaultWsdl11Definition;
import org.springframework.xml.xsd.SimpleXsdSchema;

@Configuration
class CustomerSoapConfiguration implements WsConfigurer {
    @Bean
    SimpleXsdSchema customerSchema() {
        return new SimpleXsdSchema(new ClassPathResource("soap/customers.xsd"));
    }

    @Bean
    DefaultWsdl11Definition customers(SimpleXsdSchema customerSchema) {
        var definition = new DefaultWsdl11Definition();
        definition.setPortTypeName("Customers");
        definition.setLocationUri("/ws");
        definition.setSchema(customerSchema);
        return definition;
    }

    @Bean
    PayloadValidatingInterceptor customerRequestValidator() {
        var validator = new PayloadValidatingInterceptor();
        validator.setXsdSchema(customerSchema());
        return validator;
    }

    @Override
    public void addInterceptors(List<EndpointInterceptor> interceptors) {
        interceptors.add(customerRequestValidator());
    }
}
