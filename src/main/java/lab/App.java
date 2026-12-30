package lab;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class App {
    @org.springframework.context.annotation.Bean
    static org.springframework.beans.factory.config.BeanPostProcessor databaseTimeouts() {
        return new org.springframework.beans.factory.config.BeanPostProcessor() {
            public Object postProcessBeforeInitialization(Object bean,String name) {
                if (bean instanceof com.zaxxer.hikari.HikariDataSource pool && pool.getJdbcUrl()!=null
                        && pool.getJdbcUrl().startsWith("jdbc:postgresql:")) {
                    pool.addDataSourceProperty("connectTimeout","3");
                    pool.addDataSourceProperty("socketTimeout","5");
                }
                return bean;
            }
        };
    }

    public static void main(String[] args) {
        SpringApplication.run(App.class, args);
    }
}
