pipeline {
    agent any
    tools {
        maven 'maven-3.8.1'
        jdk 'java21'
    }
    options {
        buildDiscarder(logRotator(artifactNumToKeepStr: '5'))
        timeout(time: 60, unit: 'MINUTES')
    }
    triggers {
        GenericTrigger (
            causeString: 'Triggered by develop',
            genericVariables: [[key: 'ref', value: '$.ref']],
            printContributedVariables: true,
            printPostContent: true,
            token: 'nkmotmaster'
        )
    }
    stages {
        stage ('Build') {
            steps {
                sh 'mvn clean package'
            }
            post {
                success {
                    archiveArtifacts artifacts: 'target/Nukkit-*.jar', fingerprint: true
                }
            }
        }

        /* stage ('Deploy') {
            when {
                branch "master"
            }
            steps {
                sh 'mvn -U -B deploy -Pdeploy-thin -DskipTests'
            }
        } */
    }

    post {
        always {
            deleteDir()
        }
    }
}
